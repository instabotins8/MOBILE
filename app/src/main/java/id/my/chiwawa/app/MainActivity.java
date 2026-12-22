package id.my.chiwawa.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

public class MainActivity extends Activity {
    public static final String TARGET_URL = "https://chiwawa.my.id";
    private static final int REQ_OVERLAY = 1001;
    private static final int REQ_FILE = 1002;

    public interface ThemeCallback {
        void onThemeChanged(boolean isDark);
    }

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        applySystemBarTheme(true);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1003);
        }

        // Full-Screen Edge-to-Edge WebView (tanpa top bar native yang mengganggu)
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0C120E);

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF0C120E);
        configureWebView(
            webView,
            this,
            false,
            () -> {
                try {
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null && webView != null) {
                        imm.hideSoftInputFromWindow(webView.getWindowToken(), 0);
                    }
                    if (webView != null) webView.clearFocus();
                } catch (Exception ignored) {}
            },
            null,
            this::launchFloatingOverlay,
            this::applySystemBarTheme,
            () -> injectSeamlessFloatTrigger(webView)
        );

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });

        root.addView(webView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        setContentView(root);
        webView.loadUrl(TARGET_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    private void applySystemBarTheme(boolean isDark) {
        try {
            Window w = getWindow();
            w.setStatusBarColor(isDark ? 0xFF0C120E : 0xFFF3F7F3);
            w.setNavigationBarColor(isDark ? 0xFF111813 : 0xFFF7FAF7);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = w.getInsetsController();
                if (ctrl != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(isDark ? 0 : mask, mask);
                }
            } else if (Build.VERSION.SDK_INT >= 23) {
                View decor = w.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (isDark) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                decor.setSystemUiVisibility(flags);
            }
        } catch (Exception ignored) {}
    }

    private void injectSeamlessFloatTrigger(WebView wv) {
        if (wv == null) return;
        String js = "(function(){"
            + "if(!window.ChiwawaNative||window.ChiwawaNative.isFloating())return;"
            + "var pipSvg='<svg width=\"19\" height=\"19\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.1\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><rect x=\"2.5\" y=\"4\" width=\"19\" height=\"15\" rx=\"3\"/><rect x=\"11.5\" y=\"10.5\" width=\"7.5\" height=\"5.5\" rx=\"1.2\" fill=\"currentColor\" stroke=\"none\"/></svg>';"
            + "function syncT(){try{var l=document.documentElement.getAttribute('data-theme')==='light';window.ChiwawaNative.syncTheme(!l);}catch(e){}}"
            + "function mount(){"
            + "  var hAct=document.getElementById('topActionsHome');"
            + "  if(hAct&&!document.getElementById('cwPipHomeBtn')){"
            + "    var b=document.createElement('button');"
            + "    b.id='cwPipHomeBtn';b.type='button';b.className='circle-btn';b.title='Mode Ngambang';"
            + "    b.setAttribute('aria-label','Mode Ngambang');b.innerHTML=pipSvg;"
            + "    b.onclick=function(){window.ChiwawaNative.openFloating();};"
            + "    hAct.insertBefore(b,hAct.firstChild);"
            + "  }"
            + "  var lAct=document.getElementById('topActionsLib');"
            + "  if(lAct&&!document.getElementById('cwPipLibBtn')){"
            + "    var lb=document.createElement('button');"
            + "    lb.id='cwPipLibBtn';lb.type='button';lb.className='circle-btn';lb.title='Mode Ngambang';"
            + "    lb.setAttribute('aria-label','Mode Ngambang');lb.innerHTML=pipSvg;"
            + "    lb.onclick=function(){window.ChiwawaNative.openFloating();};"
            + "    lAct.insertBefore(lb,lAct.firstChild);"
            + "  }"
            + "  var qaCard=document.querySelector('#quickActionsSheet .sheet-card');"
            + "  if(qaCard&&!document.getElementById('cwPipQaRow')){"
            + "    var row=document.createElement('button');"
            + "    row.id='cwPipQaRow';row.type='button';row.className='qa-action-row';"
            + "    row.innerHTML='<div class=\"qa-row-ico mint\">'+pipSvg+'</div><div><div class=\"qa-row-title\">Mode Ngambang (Overlay Game)</div><div class=\"qa-row-sub\">Melayang responsif di atas SA-MP &amp; aplikasi lain</div></div>';"
            + "    row.onclick=function(){if(typeof window.closeSheet==='function')window.closeSheet('quickActionsSheet');window.ChiwawaNative.openFloating();};"
            + "    var head=qaCard.querySelector('.sheet-head');"
            + "    if(head&&head.nextSibling)qaCard.insertBefore(row,head.nextSibling);else qaCard.appendChild(row);"
            + "  }"
            + "  var wHead=document.querySelector('.header-right');"
            + "  if(!hAct&&wHead&&!document.getElementById('cwPipWebBtn')){"
            + "    var wb=document.createElement('button');"
            + "    wb.id='cwPipWebBtn';wb.type='button';wb.className='icon-pill';wb.title='Mode Ngambang';"
            + "    wb.innerHTML=pipSvg;"
            + "    wb.onclick=function(){window.ChiwawaNative.openFloating();};"
            + "    wHead.insertBefore(wb,wHead.firstChild);"
            + "  }"
            + "  syncT();"
            + "}"
            + "mount();setTimeout(mount,600);"
            + "if(!window.__cwThemeObs){"
            + "  window.__cwThemeObs=new MutationObserver(syncT);"
            + "  window.__cwThemeObs.observe(document.documentElement,{attributes:true,attributeFilter:['data-theme']});"
            + "}"
            + "})();";
        wv.evaluateJavascript(js, null);
    }

    public static void configureWebView(
        WebView wv,
        Context ctx,
        boolean isFloating,
        Runnable onHideKeyboard,
        Runnable onMinimize,
        Runnable onOpenFloating,
        ThemeCallback onThemeSync,
        Runnable onPageReady
    ) {
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);

        wv.addJavascriptInterface(
            new NativeBridge(ctx, isFloating, onHideKeyboard, onMinimize, onOpenFloating, onThemeSync),
            "ChiwawaNative"
        );

        wv.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                } catch (Exception ignored) {}
            }
        });

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (url.startsWith("https://chiwawa.my.id") || url.startsWith("http://chiwawa.my.id")) {
                    if (url.contains("dl=1") || url.contains("/download/apk")) {
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            ctx.startActivity(i);
                        } catch (Exception ignored) {}
                        return true;
                    }
                    return false;
                }
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (onPageReady != null) onPageReady.run();
            }
        });
    }

    public static class NativeBridge {
        private final Context ctx;
        private final boolean floating;
        private final Runnable onHideKeyboard;
        private final Runnable onMinimize;
        private final Runnable onOpenFloating;
        private final ThemeCallback onThemeSync;
        private final Handler ui = new Handler(Looper.getMainLooper());

        public NativeBridge(
            Context ctx,
            boolean floating,
            Runnable onHideKeyboard,
            Runnable onMinimize,
            Runnable onOpenFloating,
            ThemeCallback onThemeSync
        ) {
            this.ctx = ctx.getApplicationContext();
            this.floating = floating;
            this.onHideKeyboard = onHideKeyboard;
            this.onMinimize = onMinimize;
            this.onOpenFloating = onOpenFloating;
            this.onThemeSync = onThemeSync;
        }

        @JavascriptInterface
        public void copy(String text) {
            try {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Chiwawa Link", text));
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public boolean isFloating() {
            return floating;
        }

        @JavascriptInterface
        public void hideKeyboard() {
            if (onHideKeyboard != null) ui.post(onHideKeyboard);
        }

        @JavascriptInterface
        public void minimizeToBubble() {
            if (onMinimize != null) ui.post(onMinimize);
        }

        @JavascriptInterface
        public void openFloating() {
            if (onOpenFloating != null) ui.post(onOpenFloating);
        }

        @JavascriptInterface
        public void syncTheme(boolean isDark) {
            if (onThemeSync != null) ui.post(() -> onThemeSync.onThemeChanged(isDark));
        }
    }

    private void launchFloatingOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Izinkan 'Tampil di atas aplikasi lain' untuk Chiwawa", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())
            );
            startActivityForResult(intent, REQ_OVERLAY);
            return;
        }
        startFloatingAndMinimize();
    }

    private void startFloatingAndMinimize() {
        Intent svc = new Intent(this, FloatingService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
        else startService(svc);
        Toast.makeText(this, "Mode Ngambang aktif • ketuk bubble untuk buka", Toast.LENGTH_SHORT).show();
        moveTaskToBack(true);
    }

    @Override
    protected void onActivityResult(int reqCode, int resCode, Intent data) {
        super.onActivityResult(reqCode, resCode, data);
        if (reqCode == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) startFloatingAndMinimize();
            else Toast.makeText(this, "Izin overlay belum diaktifkan", Toast.LENGTH_SHORT).show();
        } else if (reqCode == REQ_FILE) {
            if (filePathCallback != null) {
                Uri[] res = WebChromeClient.FileChooserParams.parseResult(resCode, data);
                filePathCallback.onReceiveValue(res);
                filePathCallback = null;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
