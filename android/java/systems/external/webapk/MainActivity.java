package systems.external.webapk;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.webkit.DownloadListener;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A locked-down WebView around one site.
 *
 * <ul>
 *   <li>Only https pages on the allowed hosts and the allowed domains (each
 *       with its subdomains) load; every other page and every request to
 *       another host (scripts, images, fonts) is refused. Two exceptions,
 *       never the page itself: images from the image hosts, such as badge
 *       images from img.shields.io, and, in an app built with
 *       any_resources, whatever https content an allowed page embeds
 *       (scripts, fonts, data, frames).</li>
 *   <li>In an app built with open_links, links lead to any https site, still
 *       with no address bar. Google Maps links open the Google Maps app when
 *       the phone allows it.</li>
 *   <li>No address bar, no new windows, no downloads, no file or content
 *       access, no "Web search" or "Share" on selected text.</li>
 *   <li>JavaScript and DOM storage are on. The camera is offered only to the
 *       allowed hosts, for getUserMedia() and photo inputs. A photo input
 *       opens the phone's own camera app, which writes to PhotoProvider. In an
 *       app built with new_photos_only, an input for images only offers no
 *       old photos.</li>
 * </ul>
 *
 * The start URL and the allow lists come from res/values/config.xml, which the
 * Nix build writes (android/package.nix).
 */
public final class MainActivity extends Activity {
    private static final int REQUEST_CAMERA = 1;
    private static final int REQUEST_FILE = 2;
    private static final int REQUEST_PHOTO = 3;
    private static final int REQUEST_CAMERA_FOR_PHOTO = 4;
    private static final Set<String> IMAGE_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".heic", ".heif"));
    private static final String MAPS = "com.google.android.apps.maps";
    private static final String VIDEO = PermissionRequest.RESOURCE_VIDEO_CAPTURE;

    private final Set<String> allowedHosts = new HashSet<>();
    private final Set<String> allowedDomains = new HashSet<>();
    private final Set<String> imageHosts = new HashSet<>();
    private boolean anyResources;
    private boolean newPhotosOnly;
    private boolean openLinks;
    private WebView web;
    private PermissionRequest pendingCamera;
    private ValueCallback<Uri[]> pendingFile;
    private Uri pendingPhoto;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        for (String host : getResources().getStringArray(R.array.allowed_hosts)) {
            allowedHosts.add(host.toLowerCase(Locale.ROOT));
        }
        for (String domain : getResources().getStringArray(R.array.allowed_domains)) {
            allowedDomains.add(domain.toLowerCase(Locale.ROOT));
        }
        for (String host : getResources().getStringArray(R.array.image_hosts)) {
            imageHosts.add(host.toLowerCase(Locale.ROOT));
        }
        anyResources = getResources().getBoolean(R.bool.any_resources);
        newPhotosOnly = getResources().getBoolean(R.bool.new_photos_only);
        openLinks = getResources().getBoolean(R.bool.open_links);

        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        // target=_blank and window.open() load in this view, through the
        // same host check as any other navigation.
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(true);
        if (Build.VERSION.SDK_INT >= 26) {
            s.setSafeBrowsingEnabled(true);
        }
        // Lets the site tell it runs inside the wrapper.
        s.setUserAgentString(s.getUserAgentString() + " ExternalSystemsWebApk/1");

        web.setWebViewClient(new LockedClient());
        web.setWebChromeClient(new LockedChrome());
        // An anonymous class, not a lambda: android.jar has no
        // LambdaMetafactory for javac to compile lambdas against.
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String disposition,
                    String mime, long length) {
                toast(getString(R.string.blocked_download));
            }
        });

        if (state == null || web.restoreState(state) == null) {
            web.loadUrl(getString(R.string.start_url));
        }
    }

    /** https, an allowed host or a host in an allowed domain, the default port. */
    private boolean allowed(Uri uri) {
        String host = httpsHost(uri);
        if (host == null) {
            return false;
        }
        if (allowedHosts.contains(host)) {
            return true;
        }
        for (String domain : allowedDomains) {
            // The dot matters: evilexample.com is not in example.com.
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    /** The lower-case host of an https URL on the default port, else null. */
    private static String httpsHost(Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            return null;
        }
        int port = uri.getPort();
        return port == -1 || port == 443 ? uri.getHost().toLowerCase(Locale.ROOT) : null;
    }

    /**
     * An image an allowed page embeds from an image host: a GET that is not a
     * page (not the main frame) and, when WebView says what it accepts, asks
     * for an image. A link or a frame to that host stays blocked.
     */
    private boolean allowedImage(WebResourceRequest request) {
        if (request.isForMainFrame() || !"GET".equalsIgnoreCase(request.getMethod())
                || !imageHosts.contains(httpsHost(request.getUrl()))) {
            return false;
        }
        for (Map.Entry<String, String> header : request.getRequestHeaders().entrySet()) {
            if ("accept".equalsIgnoreCase(header.getKey())) {
                return header.getValue() != null && header.getValue().startsWith("image/");
            }
        }
        return true;
    }

    /**
     * Https content inside an allowed page (a script, a font, a frame), when
     * the app is built with any_resources. Never the page itself: a link out
     * of a frame into the whole view is a main-frame request.
     */
    private boolean allowedResource(WebResourceRequest request) {
        return anyResources && !request.isForMainFrame() && httpsHost(request.getUrl()) != null;
    }

    /** A Google Maps page: www.google.com/maps or maps.google.com. */
    private static boolean isMap(Uri uri) {
        String host = httpsHost(uri);
        if ("maps.google.com".equals(host)) {
            return true;
        }
        String path = uri.getPath();
        return ("www.google.com".equals(host) || "google.com".equals(host)) && path != null
                && (path.equals("/maps") || path.startsWith("/maps/"));
    }

    /** Opens the Google Maps app. False: it is not there, or the kiosk does not allow it. */
    private boolean openMap(Uri uri) {
        // Maps runs in a task of its own, which a kiosk refuses without an
        // error unless Maps is one of its apps.
        ActivityManager activities = getSystemService(ActivityManager.class);
        DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
        if (activities.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_LOCKED
                && !policy.isLockTaskPermitted(MAPS)) {
            return false;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).setPackage(MAPS));
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** A page outside the allow lists, when the app is built with open_links. */
    private boolean allowedLink(WebResourceRequest request) {
        return openLinks && request.isForMainFrame() && httpsHost(request.getUrl()) != null;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private final class LockedClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (allowed(uri) || allowedResource(request)) {
                return false;
            }
            if (allowedLink(request)) {
                return isMap(uri) && openMap(uri);
            }
            String host = uri.getHost() != null ? uri.getHost() : uri.getScheme();
            toast(getString(R.string.blocked_page, host));
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            // data: and blob: stay in the page (a camera snapshot, say).
            if (scheme.equals("data") || scheme.equals("blob") || allowed(uri)
                    || allowedImage(request) || allowedResource(request) || allowedLink(request)) {
                return null;
            }
            return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked",
                    Collections.<String, String>emptyMap(), new ByteArrayInputStream(new byte[0]));
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // The renderer crashed or was killed: start over rather than die.
            recreate();
            return true;
        }
    }

    private final class LockedChrome extends WebChromeClient {
        @Override
        public void onPermissionRequest(PermissionRequest request) {
            boolean wantsVideo = Arrays.asList(request.getResources()).contains(VIDEO);
            if (!allowed(request.getOrigin()) || !wantsVideo) {
                request.deny();
                return;
            }
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                request.grant(new String[] {VIDEO});
                return;
            }
            if (pendingCamera != null) {
                pendingCamera.deny();
            }
            pendingCamera = request;
            requestPermissions(new String[] {Manifest.permission.CAMERA}, REQUEST_CAMERA);
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                FileChooserParams params) {
            if (pendingFile != null) {
                pendingFile.onReceiveValue(null);
            }
            pendingFile = callback;
            // createIntent() is a file picker only: it ignores `capture`.
            if (!acceptsPhoto(params)) {
                pickFile(params);
            } else if (params.isCaptureEnabled() || newPhotosOnly && acceptsOnlyImages(params)) {
                takePhoto();
            } else if (newPhotosOnly) {
                // Any file will do, a spreadsheet say: no question about photos.
                pickFile(params);
            } else {
                askPhotoOrFile(params);
            }
            return true;
        }
    }

    /** Whether a file input takes a JPEG: it says so, or names no type. */
    private static boolean acceptsPhoto(WebChromeClient.FileChooserParams params) {
        boolean named = false;
        for (String accept : params.getAcceptTypes()) {
            for (String part : accept.split(",")) {
                String type = part.trim().toLowerCase(Locale.ROOT);
                if (type.equals("*/*") || type.equals("image/*") || type.equals("image/jpeg")
                        || type.equals("image/jpg") || type.equals(".jpg") || type.equals(".jpeg")) {
                    return true;
                }
                named |= !type.isEmpty();
            }
        }
        return !named;
    }

    /** Whether a file input names image types and nothing else. */
    private static boolean acceptsOnlyImages(WebChromeClient.FileChooserParams params) {
        boolean images = false;
        for (String accept : params.getAcceptTypes()) {
            for (String part : accept.split(",")) {
                String type = part.trim().toLowerCase(Locale.ROOT);
                if (type.isEmpty()) {
                    continue;
                }
                if (!type.startsWith("image/") && !IMAGE_EXTENSIONS.contains(type)) {
                    return false;
                }
                images = true;
            }
        }
        return images;
    }

    private void askPhotoOrFile(final WebChromeClient.FileChooserParams params) {
        new AlertDialog.Builder(this)
                .setItems(new String[] {getString(R.string.take_photo), getString(R.string.choose_file)},
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (which == 0) {
                                    takePhoto();
                                } else {
                                    pickFile(params);
                                }
                            }
                        })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        finishFile(null);
                    }
                })
                .show();
    }

    private void pickFile(WebChromeClient.FileChooserParams params) {
        try {
            startActivityForResult(params.createIntent(), REQUEST_FILE);
        } catch (ActivityNotFoundException e) {
            // A kiosk may not allow the system file picker.
            toast(getString(R.string.blocked_picker));
            finishFile(null);
        }
    }

    private void takePhoto() {
        // An app that declares CAMERA must hold it to open the camera app.
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, REQUEST_CAMERA_FOR_PHOTO);
            return;
        }
        pendingPhoto = PhotoProvider.newPhoto(this);
        int grants = Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION;
        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, pendingPhoto)
                .addFlags(grants);
        camera.setClipData(ClipData.newRawUri("", pendingPhoto));
        try {
            startActivityForResult(camera, REQUEST_PHOTO);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(getString(R.string.blocked_camera));
            finishFile(null);
        }
    }

    /** Answers the page's file input. Null: nothing chosen, and it can ask again. */
    private void finishFile(Uri[] files) {
        if (pendingFile != null) {
            pendingFile.onReceiveValue(files);
        }
        pendingFile = null;
        pendingPhoto = null;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (code == REQUEST_CAMERA_FOR_PHOTO) {
            if (granted) {
                takePhoto();
            } else {
                toast(getString(R.string.blocked_camera));
                finishFile(null);
            }
            return;
        }
        if (code != REQUEST_CAMERA || pendingCamera == null) {
            return;
        }
        if (granted) {
            pendingCamera.grant(new String[] {VIDEO});
        } else {
            pendingCamera.deny();
        }
        pendingCamera = null;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == REQUEST_FILE) {
            finishFile(WebChromeClient.FileChooserParams.parseResult(result, data));
            return;
        }
        if (code == REQUEST_PHOTO) {
            boolean taken = result == RESULT_OK && pendingPhoto != null
                    && PhotoProvider.isTaken(this, pendingPhoto);
            finishFile(taken ? new Uri[] {pendingPhoto} : null);
            return;
        }
        super.onActivityResult(code, result, data);
    }

    /** Selected text keeps Cut, Copy, Paste and Select all: no Web search, Share or Translate. */
    @Override
    public void onActionModeStarted(ActionMode mode) {
        Menu menu = mode.getMenu();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            int id = item.getItemId();
            // Hidden, not removed: text-processing items can share one id.
            item.setVisible(id == android.R.id.cut || id == android.R.id.copy
                    || id == android.R.id.paste || id == android.R.id.selectAll);
        }
        super.onActionModeStarted(mode);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        web.saveState(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
