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
 *   <li>Only https pages on the allowed hosts load; every other page and every
 *       request to another host (scripts, images, fonts) is refused. The one
 *       exception: images (never pages) from the image hosts, such as badge
 *       images from img.shields.io.</li>
 *   <li>No address bar, no new windows, no downloads, no file or content
 *       access, no "Web search" or "Share" on selected text.</li>
 *   <li>JavaScript and DOM storage are on. The camera is offered only to the
 *       allowed hosts, for getUserMedia() and photo inputs.</li>
 * </ul>
 *
 * The start URL, allowed hosts and image hosts come from res/values/config.xml,
 * which the Nix build writes (android/package.nix).
 */
public final class MainActivity extends Activity {
    private static final int REQUEST_CAMERA = 1;
    private static final int REQUEST_FILE = 2;
    private static final String VIDEO = PermissionRequest.RESOURCE_VIDEO_CAPTURE;

    private final Set<String> allowedHosts = new HashSet<>();
    private final Set<String> imageHosts = new HashSet<>();
    private WebView web;
    private PermissionRequest pendingCamera;
    private ValueCallback<Uri[]> pendingFile;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        for (String host : getResources().getStringArray(R.array.allowed_hosts)) {
            allowedHosts.add(host.toLowerCase(Locale.ROOT));
        }
        for (String host : getResources().getStringArray(R.array.image_hosts)) {
            imageHosts.add(host.toLowerCase(Locale.ROOT));
        }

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

    /** https, an allowed host, the default port. */
    private boolean allowed(Uri uri) {
        return onHosts(uri, allowedHosts);
    }

    /** https, one of hosts, the default port. */
    private static boolean onHosts(Uri uri, Set<String> hosts) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        String host = uri.getHost();
        int port = uri.getPort();
        return host != null
                && hosts.contains(host.toLowerCase(Locale.ROOT))
                && (port == -1 || port == 443);
    }

    /**
     * An image an allowed page embeds from an image host: a GET that is not a
     * page (not the main frame) and, when WebView says what it accepts, asks
     * for an image. A link or a frame to that host stays blocked.
     */
    private boolean allowedImage(WebResourceRequest request) {
        if (request.isForMainFrame() || !"GET".equalsIgnoreCase(request.getMethod())
                || !onHosts(request.getUrl(), imageHosts)) {
            return false;
        }
        for (Map.Entry<String, String> header : request.getRequestHeaders().entrySet()) {
            if ("accept".equalsIgnoreCase(header.getKey())) {
                return header.getValue() != null && header.getValue().startsWith("image/");
            }
        }
        return true;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private final class LockedClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (allowed(uri)) {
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
            if (scheme.equals("data") || scheme.equals("blob") || allowed(uri) || allowedImage(request)) {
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
