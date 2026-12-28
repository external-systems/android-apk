package systems.external.webapk;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
 *   <li>No address bar, no new windows, no downloads, no file or content
 *       access, no "Web search" or "Share" on selected text.</li>
 *   <li>JavaScript and DOM storage are on. The camera is offered only to the
 *       allowed hosts, for getUserMedia() and photo inputs.</li>
 * </ul>
 *
 * The start URL and the allow lists come from res/values/config.xml, which the
 * Nix build writes (android/package.nix).
 */
public final class MainActivity extends Activity {
    private static final int REQUEST_CAMERA = 1;
    private static final int REQUEST_FILE = 2;
    private static final String VIDEO = PermissionRequest.RESOURCE_VIDEO_CAPTURE;

    private final Set<String> allowedHosts = new HashSet<>();
    private final Set<String> allowedDomains = new HashSet<>();
    private final Set<String> imageHosts = new HashSet<>();
    private boolean anyResources;
    private WebView web;
    private PermissionRequest pendingCamera;
    private ValueCallback<Uri[]> pendingFile;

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
                    || allowedImage(request) || allowedResource(request)) {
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
            try {
                startActivityForResult(params.createIntent(), REQUEST_FILE);
                return true;
            } catch (ActivityNotFoundException e) {
                // A kiosk may not allow the system file picker.
                pendingFile = null;
                toast(getString(R.string.blocked_picker));
                return false;
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != REQUEST_CAMERA || pendingCamera == null) {
            return;
        }
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            pendingCamera.grant(new String[] {VIDEO});
        } else {
            pendingCamera.deny();
        }
        pendingCamera = null;
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == REQUEST_FILE && pendingFile != null) {
            pendingFile.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            pendingFile = null;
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
