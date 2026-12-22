package id.my.chiwawa.app;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.Locale;

public class FloatingService extends Service {
    public static final String ACTION_CLOSE = "id.my.chiwawa.app.CLOSE_FLOAT";
    private static final String CHANNEL_ID = "chiwawa_floating_ch";
    private static final String PREFS_NAME = "chiwawa_float_prefs_v3";
    private static final int NOTIF_ID = 707;

    private static final int ICO_OPACITY = 1;
    private static final int ICO_SIZE = 2;
    private static final int ICO_FULLAPP = 3;
    private static final int ICO_MINIMIZE = 4;
    private static final int ICO_CLOSE = 5;

    private WindowManager wm;
    private SharedPreferences prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private View bubbleView;
    private View trashView;
    private View windowView;
    private FrameLayout topHandleBar;
    private View handlePillView;
    private LinearLayout quickMenu;
    private WebView overlayWebView;

    private GradientDrawable cardBgDrawable;
    private GradientDrawable quickMenuBgDrawable;
    private GradientDrawable bubbleBgDrawable;
    private GradientDrawable trashBgDrawable;

    private WindowManager.LayoutParams bubbleParams;
    private WindowManager.LayoutParams trashParams;
    private WindowManager.LayoutParams windowParams;

    private boolean isExpanded = false;
    private boolean isFoldingAnim = false;
    private boolean isDarkTheme = true;
    private boolean isOverTrash = false;
    private int opacityLevel = 0; // 0 = 100%, 1 = 85%, 2 = 65%
    private final float[] OPACITIES = new float[]{ 1.0f, 0.85f, 0.65f };
    private int sizeMode = 0; // 0 = Kompak, 1 = Sedang, 2 = Besar
    private int lastOrientation = Configuration.ORIENTATION_UNDEFINED;
    private long lastOutsideTapMs = 0L;
    private long lastBarTapMs = 0L;
    private long lastScalePushMs = 0L;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CLOSE.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotif();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        lastOrientation = getResources().getConfiguration().orientation;
        buildTrashView();
        buildBubbleView();
        buildWindowView();
        showBubble();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation;
            hideKeyboardAndDefocus();
            hideQuickMenu();
            applySavedOrDefaultWindowBounds(false);
            applySmartWebScaling(true);
            clampBubbleToScreen(true, false);
        }
    }

    private void startForegroundNotif() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Chiwawa Floating Studio", NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent closeIntent = new Intent(this, FloatingService.class);
        closeIntent.setAction(ACTION_CLOSE);
        PendingIntent closePi = PendingIntent.getService(
            this, 1, closeIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);

        Notification notif = nb
            .setContentTitle("Chiwawa Floating Aktif")
            .setContentText("Ketuk bubble untuk buka • geser ke bawah untuk tutup")
            .setSmallIcon(R.drawable.ic_notif)
            .setContentIntent(openPi)
            .addAction(0, "Tutup Overlay", closePi)
            .setOngoing(true)
            .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private boolean isLandscapeNow() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.widthPixels > dm.heightPixels;
    }

    private String orientPrefix() {
        return isLandscapeNow() ? "land_" : "port_";
    }

    private void saveWindowBounds() {
        if (prefs == null || windowParams == null) return;
        String p = orientPrefix();
        prefs.edit()
            .putInt(p + "w", windowParams.width)
            .putInt(p + "h", windowParams.height)
            .putInt(p + "x", windowParams.x)
            .putInt(p + "y", windowParams.y)
            .apply();
    }

    private void clearSavedSizeForCurrentOrient() {
        if (prefs == null) return;
        String p = orientPrefix();
        prefs.edit().remove(p + "w").remove(p + "h").apply();
    }

    private void hideQuickMenu() {
        if (quickMenu != null && quickMenu.getVisibility() == View.VISIBLE) {
            quickMenu.setVisibility(View.GONE);
        }
    }

    private void toggleQuickMenu() {
        if (quickMenu == null) return;
        hideKeyboardAndDefocus();
        quickMenu.setVisibility(quickMenu.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    private void applyOverlayTheme(boolean isDark) {
        isDarkTheme = isDark;
        try {
            if (cardBgDrawable != null) {
                cardBgDrawable.setColor(isDark ? 0xFF0C120E : 0xFFF3F7F3);
                cardBgDrawable.setStroke(dp(1), isDark ? 0x558AE09F : 0x441B6E36);
            }
            if (topHandleBar != null) {
                topHandleBar.setBackgroundColor(isDark ? 0xFF131D16 : 0xFFE5EFE7);
            }
            if (handlePillView != null) {
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(dp(99));
                pill.setColor(isDark ? 0xAA8AE09F : 0xAA1B6E36);
                handlePillView.setBackground(pill);
            }
            if (quickMenuBgDrawable != null) {
                quickMenuBgDrawable.setColor(isDark ? 0xF5142018 : 0xF5FFFFFF);
                quickMenuBgDrawable.setStroke(dp(1), isDark ? 0x668AE09F : 0x441B6E36);
            }
            if (bubbleBgDrawable != null) {
                bubbleBgDrawable.setColor(isDark ? 0xFF112016 : 0xFFFFFFFF);
                bubbleBgDrawable.setStroke(dp(2), isDark ? 0xFF8AE09F : 0xFF1B6E36);
            }
            if (overlayWebView != null) {
                overlayWebView.setBackgroundColor(isDark ? 0xFF0C120E : 0xFFF3F7F3);
            }
        } catch (Exception ignored) {}
    }

    /**
     * SMART ADAPTIVE SCALING:
     * Menjaga seluruh tampilan mobile.html / web.html tetap 100% utuh, proporsional,
     * dan tidak kepotong saat jendela ngambang diperkecil atau diputar ke Landscape!
     */
    private void applySmartWebScaling(boolean immediate) {
        if (overlayWebView == null || windowParams == null) return;
        long now = System.currentTimeMillis();
        if (!immediate && (now - lastScalePushMs) < 55L) return;
        lastScalePushMs = now;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        float widthDp = windowParams.width / dm.density;
        float heightDp = windowParams.height / dm.density;
        float scale = Math.min(1.0f, Math.max(0.54f, widthDp / 374f));
        boolean shortMode = heightDp < 365f;
        String scaleStr = String.format(Locale.US, "%.3f", scale);

        String js = "(function(){"
            + "var doc=document.documentElement;"
            + "doc.style.zoom='" + scaleStr + "';"
            + "doc.classList.add('cw-float-mode');"
            + "doc.classList.toggle('cw-float-short'," + (shortMode ? "true" : "false") + ");"
            + "if(!document.getElementById('cwFloatSmartCss')){"
            + "  var st=document.createElement('style');"
            + "  st.id='cwFloatSmartCss';"
            + "  st.textContent="
            + "    'html.cw-float-mode,html.cw-float-mode body{width:100%!important;max-width:none!important;overflow-x:clip!important;}'"
            + "    +'html.cw-float-mode .app-shell,html.cw-float-mode .bottom-nav-inner{max-width:none!important;width:100%!important;}'"
            + "    +'html.cw-float-mode .mini-float{width:calc(100% - 20px)!important;max-width:none!important;bottom:68px!important;}'"
            + "    +'html.cw-float-mode .top-bar{padding:10px 14px 8px!important;}'"
            + "    +'html.cw-float-mode .view-pane{gap:14px!important;}'"
            + "    +'html.cw-float-mode .bottom-nav{padding:6px 8px 8px!important;}'"
            + "    +'html.cw-float-mode body{padding-bottom:128px!important;}'"
            + "    +'html.cw-float-mode .sheet-card,html.cw-float-mode .lp-sheet{max-height:88%!important;max-width:none!important;}'"
            + "    +'html.cw-float-short .greet-block{display:none!important;}'"
            + "    +'html.cw-float-short .hero-radio{padding:14px!important;gap:7px!important;}'"
            + "    +'html.cw-float-short .qa-tile{width:102px!important;height:94px!important;padding:10px!important;}'"
            + "    +'html.cw-float-short .cover-card{width:120px!important;}'"
            + "    +'html.cw-float-short .cover-img-box{width:120px!important;height:120px!important;}';"
            + "  document.head.appendChild(st);"
            + "}"
            + "if(window.ChiwawaNative&&window.ChiwawaNative.syncTheme){"
            + "  var l=doc.getAttribute('data-theme')==='light';"
            + "  window.ChiwawaNative.syncTheme(!l);"
            + "}"
            + "if(!window.__cwFloatThemeObs){"
            + "  window.__cwFloatThemeObs=new MutationObserver(function(){"
            + "    var l=doc.getAttribute('data-theme')==='light';"
            + "    if(window.ChiwawaNative)window.ChiwawaNative.syncTheme(!l);"
            + "  });"
            + "  window.__cwFloatThemeObs.observe(doc,{attributes:true,attributeFilter:['data-theme']});"
            + "}"
            + "})();";

        uiHandler.post(() -> {
            if (overlayWebView != null) overlayWebView.evaluateJavascript(js, null);
        });
    }

    private void hideKeyboardAndDefocus() {
        try {
            if (overlayWebView != null) {
                overlayWebView.evaluateJavascript(
                    "(function(){var a=document.activeElement;if(a&&a.blur)a.blur();})();",
                    null
                );
                overlayWebView.clearFocus();
            }
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                if (overlayWebView != null && overlayWebView.getWindowToken() != null) {
                    imm.hideSoftInputFromWindow(overlayWebView.getWindowToken(), 0);
                }
                if (windowView != null && windowView.getWindowToken() != null) {
                    imm.hideSoftInputFromWindow(windowView.getWindowToken(), 0);
                }
            }
            if (windowParams != null) {
                int newFlags = windowParams.flags | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                if (newFlags != windowParams.flags) {
                    windowParams.flags = newFlags;
                    if (isExpanded && windowView != null && windowView.getParent() != null) {
                        wm.updateViewLayout(windowView, windowParams);
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void ensureWindowFocusable() {
        try {
            if (windowParams != null && (windowParams.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0) {
                windowParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                if (isExpanded && windowView != null && windowView.getParent() != null) {
                    wm.updateViewLayout(windowView, windowParams);
                }
            }
        } catch (Exception ignored) {}
    }

    private void buildTrashView() {
        int size = dp(52);
        FrameLayout wrap = new FrameLayout(this);
        trashBgDrawable = new GradientDrawable();
        trashBgDrawable.setShape(GradientDrawable.OVAL);
        trashBgDrawable.setColor(0xCC181C24);
        trashBgDrawable.setStroke(dp(1.5f), 0x88FFFFFF);
        wrap.setBackground(trashBgDrawable);
        wrap.setElevation(dp(10));

        View xIcon = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                p.setColor(0xFFFFFFFF);
                p.setStrokeWidth(dp(2.2f));
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            @Override
            protected void onDraw(Canvas c) {
                float cx = getWidth() / 2f;
                float cy = getHeight() / 2f;
                float r = dp(7);
                c.drawLine(cx - r, cy - r, cx + r, cy + r, p);
                c.drawLine(cx + r, cy - r, cx - r, cy + r, p);
            }
        };
        wrap.addView(xIcon, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        trashParams = new WindowManager.LayoutParams(
            size, size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        trashParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        trashParams.y = dp(30);
        trashView = wrap;
    }

    private void showTrashZone(boolean show) {
        if (trashView == null) return;
        try {
            if (show && trashView.getParent() == null) {
                trashView.setAlpha(0f);
                trashView.setScaleX(0.8f);
                trashView.setScaleY(0.8f);
                wm.addView(trashView, trashParams);
                trashView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120).start();
            } else if (!show && trashView.getParent() != null) {
                wm.removeView(trashView);
            }
        } catch (Exception ignored) {}
    }

    private void updateTrashHighlight(boolean hot) {
        if (hot == isOverTrash) return;
        isOverTrash = hot;
        if (trashBgDrawable != null) {
            trashBgDrawable.setColor(hot ? 0xEEEF4444 : 0xCC181C24);
            trashBgDrawable.setStroke(dp(1.5f), hot ? 0xFFFFFFFF : 0x88FFFFFF);
        }
        if (trashView != null) {
            trashView.animate().scaleX(hot ? 1.18f : 1f).scaleY(hot ? 1.18f : 1f).setDuration(100).start();
            if (hot) {
                try { trashView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Exception ignored) {}
            }
        }
    }

    private void buildBubbleView() {
        int size = dp(48);
        FrameLayout wrap = new FrameLayout(this);

        bubbleBgDrawable = new GradientDrawable();
        bubbleBgDrawable.setShape(GradientDrawable.OVAL);
        bubbleBgDrawable.setColor(0xFF112016);
        bubbleBgDrawable.setStroke(dp(2), 0xFF8AE09F);
        wrap.setBackground(bubbleBgDrawable);
        wrap.setPadding(dp(3), dp(3), dp(3), dp(3));
        wrap.setElevation(dp(8));

        ImageView img = new ImageView(this);
        img.setImageResource(R.drawable.ic_launcher);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable clip = new GradientDrawable();
        clip.setShape(GradientDrawable.OVAL);
        img.setBackground(clip);
        img.setClipToOutline(true);
        wrap.addView(img, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        bubbleParams = new WindowManager.LayoutParams(
            size, size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = prefs.getInt("bub_x", dp(10));
        bubbleParams.y = prefs.getInt("bub_y", dp(100));

        wrap.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = bubbleParams.x;
                        initY = bubbleParams.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        moved = false;
                        isOverTrash = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - downX);
                        int dy = Math.round(e.getRawY() - downY);
                        if (!moved && (Math.abs(dx) > 10 || Math.abs(dy) > 10)) {
                            moved = true;
                            showTrashZone(true);
                        }
                        if (moved) {
                            bubbleParams.x = initX + dx;
                            bubbleParams.y = initY + dy;
                            try { wm.updateViewLayout(bubbleView, bubbleParams); } catch (Exception ignored) {}

                            float bubCx = bubbleParams.x + (bubbleParams.width / 2f);
                            float bubCy = bubbleParams.y + (bubbleParams.height / 2f);
                            float trashCx = dm.widthPixels / 2f;
                            float trashCy = dm.heightPixels - dp(56);
                            double dist = Math.hypot(bubCx - trashCx, bubCy - trashCy);
                            updateTrashHighlight(dist < dp(68));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        showTrashZone(false);
                        if (moved && isOverTrash) {
                            isOverTrash = false;
                            Toast.makeText(FloatingService.this, "Mode Ngambang ditutup", Toast.LENGTH_SHORT).show();
                            stopSelf();
                            return true;
                        }
                        isOverTrash = false;
                        if (!moved) {
                            showWindow();
                        } else {
                            clampBubbleToScreen(true, true);
                        }
                        return true;
                }
                return false;
            }
        });

        bubbleView = wrap;
    }

    private void buildWindowView() {
        final int barHeightPx = dp(22);

        FrameLayout rootOverlay = new FrameLayout(this) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                int act = ev.getAction();
                if (act == MotionEvent.ACTION_OUTSIDE) {
                    hideKeyboardAndDefocus();
                    hideQuickMenu();
                    long now = System.currentTimeMillis();
                    if (now - lastOutsideTapMs <= 280) {
                        lastOutsideTapMs = 0L;
                        showBubbleAnimated();
                    } else {
                        lastOutsideTapMs = now;
                    }
                    return false;
                }
                if (act == MotionEvent.ACTION_DOWN && ev.getY() > barHeightPx) {
                    if (quickMenu != null && quickMenu.getVisibility() == View.VISIBLE && ev.getY() > barHeightPx + dp(46)) {
                        hideQuickMenu();
                    }
                    ensureWindowFocusable();
                }
                return super.dispatchTouchEvent(ev);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    hideKeyboardAndDefocus();
                    hideQuickMenu();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };

        cardBgDrawable = new GradientDrawable();
        cardBgDrawable.setColor(0xFF0C120E);
        cardBgDrawable.setCornerRadius(dp(18));
        cardBgDrawable.setStroke(dp(1), 0x558AE09F);
        rootOverlay.setBackground(cardBgDrawable);
        rootOverlay.setClipToOutline(true);
        rootOverlay.setElevation(dp(14));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);

        // SLIM MODERN HANDLE BAR (Pil halus di tengah, adaptif tema)
        topHandleBar = new FrameLayout(this);
        topHandleBar.setBackgroundColor(0xFF131D16);

        handlePillView = new View(this);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(dp(99));
        pillBg.setColor(0xAA8AE09F);
        handlePillView.setBackground(pillBg);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(dp(36), dp(4));
        pillLp.gravity = Gravity.CENTER;
        topHandleBar.addView(handlePillView, pillLp);

        topHandleBar.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        hideKeyboardAndDefocus();
                        initX = windowParams.x;
                        initY = windowParams.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - downX);
                        int dy = Math.round(e.getRawY() - downY);
                        if (Math.abs(dx) > 8 || Math.abs(dy) > 8) moved = true;
                        int nx = initX + dx;
                        int ny = initY + dy;
                        int minX = -windowParams.width + dp(64);
                        int maxX = dm.widthPixels - dp(64);
                        int minY = dp(6);
                        int maxY = dm.heightPixels - dp(44);
                        windowParams.x = Math.max(minX, Math.min(maxX, nx));
                        windowParams.y = Math.max(minY, Math.min(maxY, ny));
                        try { wm.updateViewLayout(windowView, windowParams); } catch (Exception ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            saveWindowBounds();
                        } else {
                            long now = System.currentTimeMillis();
                            if (now - lastBarTapMs <= 280) {
                                lastBarTapMs = 0L;
                                hideQuickMenu();
                                showBubbleAnimated();
                            } else {
                                lastBarTapMs = now;
                                toggleQuickMenu();
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        card.addView(topHandleBar, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, barHeightPx
        ));

        overlayWebView = new WebView(this);
        overlayWebView.setBackgroundColor(0xFF0C120E);
        overlayWebView.setFocusable(true);
        overlayWebView.setFocusableInTouchMode(true);
        MainActivity.configureWebView(
            overlayWebView,
            this,
            true,
            this::hideKeyboardAndDefocus,
            this::showBubbleAnimated,
            null,
            this::applyOverlayTheme,
            () -> {
                applySmartWebScaling(true);
                uiHandler.postDelayed(() -> applySmartWebScaling(true), 450);
            }
        );
        overlayWebView.loadUrl(MainActivity.TARGET_URL);

        card.addView(overlayWebView, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        rootOverlay.addView(card, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // FLOATING CONTROL DOCK (5 Ikon Vektor Tajam — 100% Anti-Wrap & Anti-Kepotong)
        quickMenu = new LinearLayout(this);
        quickMenu.setOrientation(LinearLayout.HORIZONTAL);
        quickMenu.setGravity(Gravity.CENTER_VERTICAL);
        quickMenu.setPadding(dp(5), dp(4), dp(5), dp(4));
        quickMenuBgDrawable = new GradientDrawable();
        quickMenuBgDrawable.setColor(0xF5142018);
        quickMenuBgDrawable.setCornerRadius(dp(99));
        quickMenuBgDrawable.setStroke(dp(1), 0x668AE09F);
        quickMenu.setBackground(quickMenuBgDrawable);
        quickMenu.setElevation(dp(12));
        quickMenu.setVisibility(View.GONE);

        quickMenu.addView(makeVectorDockBtn(ICO_OPACITY, false, v -> { toggleOpacity(); hideQuickMenu(); }));
        quickMenu.addView(makeVectorDockBtn(ICO_SIZE, false, v -> { cycleWindowSize(); hideQuickMenu(); }));
        quickMenu.addView(makeVectorDockBtn(ICO_FULLAPP, false, v -> { hideQuickMenu(); openFullApp(); }));
        quickMenu.addView(makeVectorDockBtn(ICO_MINIMIZE, false, v -> { hideQuickMenu(); showBubbleAnimated(); }));
        quickMenu.addView(makeVectorDockBtn(ICO_CLOSE, true, v -> stopSelf()));

        FrameLayout.LayoutParams qmLp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT
        );
        qmLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        qmLp.topMargin = barHeightPx + dp(5);
        rootOverlay.addView(quickMenu, qmLp);

        // SUDUT DRAG-RESIZE VEKTOR + REAL-TIME SMART AUTO-SCALE
        View resizeGrip = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            {
                p.setStrokeWidth(dp(1.8f));
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            @Override
            protected void onDraw(Canvas c) {
                super.onDraw(c);
                p.setColor(isDarkTheme ? 0xCC8AE09F : 0xCC1B6E36);
                float w = getWidth();
                float h = getHeight();
                c.drawLine(w - dp(4), h - dp(11), w - dp(11), h - dp(4), p);
                c.drawLine(w - dp(4), h - dp(6), w - dp(6), h - dp(4), p);
            }
        };

        FrameLayout.LayoutParams gripLp = new FrameLayout.LayoutParams(dp(26), dp(26));
        gripLp.gravity = Gravity.BOTTOM | Gravity.END;
        rootOverlay.addView(resizeGrip, gripLp);

        resizeGrip.setOnTouchListener(new View.OnTouchListener() {
            int startW, startH;
            float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                int minW = dp(204);
                int minH = dp(220);
                int maxW = (int) (dm.widthPixels * 0.95f);
                int maxH = (int) (dm.heightPixels * 0.92f);

                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        hideKeyboardAndDefocus();
                        hideQuickMenu();
                        startW = windowParams.width;
                        startH = windowParams.height;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - downX);
                        int dy = Math.round(e.getRawY() - downY);
                        windowParams.width = Math.max(minW, Math.min(maxW, startW + dx));
                        windowParams.height = Math.max(minH, Math.min(maxH, startH + dy));
                        try { wm.updateViewLayout(windowView, windowParams); } catch (Exception ignored) {}
                        applySmartWebScaling(false);
                        return true;
                    case MotionEvent.ACTION_UP:
                        applySmartWebScaling(true);
                        saveWindowBounds();
                        return true;
                }
                return false;
            }
        });

        int[] dims = getSizeForMode(0);
        windowParams = new WindowManager.LayoutParams(
            dims[0], dims[1],
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        windowParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        windowParams.gravity = Gravity.TOP | Gravity.START;
        windowParams.x = dp(10);
        windowParams.y = dp(24);

        windowView = rootOverlay;
        applySavedOrDefaultWindowBounds(false);
    }

    private View makeVectorDockBtn(final int iconType, final boolean danger, View.OnClickListener onClick) {
        int size = dp(31);
        View btn = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
            final RectF rf = new RectF();
            final Path path = new Path();
            {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.7f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                fillP.setStyle(Paint.Style.FILL);
            }

            @Override
            protected void onDraw(Canvas c) {
                float w = getWidth();
                float h = getHeight();
                float cx = w / 2f;
                float cy = h / 2f;
                int fg = danger ? 0xFFFCA5A5 : (isDarkTheme ? 0xFFEEF5EF : 0xFF121A14);
                p.setColor(fg);
                fillP.setColor(fg);

                if (iconType == ICO_OPACITY) {
                    float r = dp(5.5f);
                    c.drawCircle(cx, cy, r, p);
                    rf.set(cx - r, cy - r, cx + r, cy + r);
                    c.drawArc(rf, 90, 180, true, fillP);
                } else if (iconType == ICO_SIZE) {
                    float d = dp(5.5f);
                    // Panah diagonal resize (pojok kiri atas & kanan bawah)
                    c.drawLine(cx - d, cy - d, cx - d + dp(4), cy - d, p);
                    c.drawLine(cx - d, cy - d, cx - d, cy - d + dp(4), p);
                    c.drawLine(cx + d, cy + d, cx + d - dp(4), cy + d, p);
                    c.drawLine(cx + d, cy + d, cx + d, cy + d - dp(4), p);
                    c.drawLine(cx - d, cy - d, cx + d, cy + d, p);
                } else if (iconType == ICO_FULLAPP) {
                    float d = dp(5.5f);
                    c.drawLine(cx - d, cy + d, cx + d, cy - d, p);
                    c.drawLine(cx + d - dp(4.5f), cy - d, cx + d, cy - d, p);
                    c.drawLine(cx + d, cy - d, cx + d, cy - d + dp(4.5f), p);
                } else if (iconType == ICO_MINIMIZE) {
                    float d = dp(5.5f);
                    c.drawLine(cx - d, cy + dp(1), cx + d, cy + dp(1), p);
                } else if (iconType == ICO_CLOSE) {
                    float d = dp(4.8f);
                    c.drawLine(cx - d, cy - d, cx + d, cy + d, p);
                    c.drawLine(cx + d, cy - d, cx - d, cy + d, p);
                }
            }
        };

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(danger ? 0x33EF4444 : 0x228AE09F);
        btn.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.leftMargin = dp(2.5f);
        lp.rightMargin = dp(2.5f);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private void openFullApp() {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
            showBubbleAnimated();
        } catch (Exception ignored) {}
    }

    private int[] getSizeForMode(int mode) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels;
        int sh = dm.heightPixels;
        boolean isLandscape = sw > sh;

        if (isLandscape) {
            if (mode == 0) return new int[]{ Math.max(dp(220), Math.min(dp(250), (int)(sw * 0.36f))), Math.min(dp(300), (int)(sh * 0.84f)) };
            if (mode == 1) return new int[]{ Math.min(dp(300), (int)(sw * 0.46f)), Math.min(dp(340), (int)(sh * 0.90f)) };
            return new int[]{ Math.min(dp(365), (int)(sw * 0.58f)), (int)(sh * 0.93f) };
        } else {
            if (mode == 0) return new int[]{ Math.max(dp(235), Math.min(dp(260), (int)(sw * 0.68f))), Math.min(dp(390), (int)(sh * 0.50f)) };
            if (mode == 1) return new int[]{ Math.min(dp(310), (int)(sw * 0.82f)), Math.min(dp(500), (int)(sh * 0.63f)) };
            return new int[]{ (int)(sw * 0.93f), (int)(sh * 0.76f) };
        }
    }

    private void applySavedOrDefaultWindowBounds(boolean forcePreset) {
        if (windowParams == null) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels;
        int sh = dm.heightPixels;
        String p = orientPrefix();

        int savedW = forcePreset ? 0 : prefs.getInt(p + "w", 0);
        int savedH = forcePreset ? 0 : prefs.getInt(p + "h", 0);
        if (savedW >= dp(204) && savedH >= dp(220)) {
            windowParams.width = Math.min(savedW, (int)(sw * 0.95f));
            windowParams.height = Math.min(savedH, (int)(sh * 0.92f));
        } else {
            int[] dims = getSizeForMode(sizeMode);
            windowParams.width = dims[0];
            windowParams.height = dims[1];
        }

        int savedX = prefs.getInt(p + "x", dp(10));
        int savedY = prefs.getInt(p + "y", dp(24));
        windowParams.x = Math.max(0, Math.min(savedX, Math.max(0, sw - windowParams.width)));
        windowParams.y = Math.max(dp(6), Math.min(savedY, Math.max(dp(6), sh - windowParams.height)));

        if (isExpanded && windowView != null && windowView.getParent() != null) {
            try { wm.updateViewLayout(windowView, windowParams); } catch (Exception ignored) {}
        }
    }

    private void clampBubbleToScreen(boolean snapEdge, boolean animate) {
        if (bubbleParams == null) return;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels;
        int sh = dm.heightPixels;
        int targetX = bubbleParams.x;
        if (snapEdge) {
            int center = bubbleParams.x + (bubbleParams.width / 2);
            targetX = center < (sw / 2) ? dp(8) : Math.max(dp(8), sw - bubbleParams.width - dp(8));
        } else {
            targetX = Math.max(0, Math.min(bubbleParams.x, Math.max(0, sw - bubbleParams.width)));
        }
        int targetY = Math.max(dp(18), Math.min(bubbleParams.y, Math.max(dp(18), sh - bubbleParams.height - dp(18))));
        bubbleParams.y = targetY;

        if (animate && !isExpanded && bubbleView != null && bubbleView.getParent() != null) {
            final int startX = bubbleParams.x;
            final int endX = targetX;
            ValueAnimator va = ValueAnimator.ofInt(startX, endX);
            va.setDuration(180);
            va.setInterpolator(new DecelerateInterpolator());
            va.addUpdateListener(anim -> {
                bubbleParams.x = (Integer) anim.getAnimatedValue();
                if (!isExpanded && bubbleView != null && bubbleView.getParent() != null) {
                    try { wm.updateViewLayout(bubbleView, bubbleParams); } catch (Exception ignored) {}
                }
            });
            va.start();
        } else {
            bubbleParams.x = targetX;
            if (!isExpanded && bubbleView != null && bubbleView.getParent() != null) {
                try { wm.updateViewLayout(bubbleView, bubbleParams); } catch (Exception ignored) {}
            }
        }

        prefs.edit().putInt("bub_x", targetX).putInt("bub_y", targetY).apply();
    }

    private void cycleWindowSize() {
        hideKeyboardAndDefocus();
        sizeMode = (sizeMode + 1) % 3;
        clearSavedSizeForCurrentOrient();
        applySavedOrDefaultWindowBounds(true);
        applySmartWebScaling(true);
        saveWindowBounds();
        String[] labels = new String[]{ "Ukuran: Kompak", "Ukuran: Sedang", "Ukuran: Besar" };
        Toast.makeText(this, labels[sizeMode], Toast.LENGTH_SHORT).show();
    }

    private void toggleOpacity() {
        hideKeyboardAndDefocus();
        opacityLevel = (opacityLevel + 1) % OPACITIES.length;
        if (windowView != null) windowView.setAlpha(OPACITIES[opacityLevel]);
        String[] labels = new String[]{ "Transparansi: 100%", "Transparansi: 85%", "Transparansi: 65%" };
        Toast.makeText(this, labels[opacityLevel], Toast.LENGTH_SHORT).show();
    }

    private void showBubbleAnimated() {
        if (!isExpanded || isFoldingAnim || windowView == null) {
            showBubble();
            return;
        }
        isFoldingAnim = true;
        hideKeyboardAndDefocus();
        hideQuickMenu();
        windowView.animate()
            .alpha(0f)
            .scaleX(0.88f)
            .scaleY(0.88f)
            .setDuration(120)
            .withEndAction(() -> {
                isFoldingAnim = false;
                showBubble();
            })
            .start();
    }

    private void showBubble() {
        hideKeyboardAndDefocus();
        hideQuickMenu();
        if (windowView != null && windowView.getParent() != null) {
            try { wm.removeView(windowView); } catch (Exception ignored) {}
        }
        clampBubbleToScreen(true, false);
        if (bubbleView != null && bubbleView.getParent() == null) {
            try { wm.addView(bubbleView, bubbleParams); } catch (Exception ignored) {}
        }
        isExpanded = false;
    }

    private void showWindow() {
        isFoldingAnim = false;
        showTrashZone(false);
        if (bubbleView != null && bubbleView.getParent() != null) {
            try { wm.removeView(bubbleView); } catch (Exception ignored) {}
        }
        applySavedOrDefaultWindowBounds(false);
        if (windowView != null) {
            windowView.animate().cancel();
            windowView.setScaleX(0.92f);
            windowView.setScaleY(0.92f);
            windowView.setAlpha(0f);
            if (windowView.getParent() == null) {
                try { wm.addView(windowView, windowParams); } catch (Exception ignored) {}
            }
            windowView.animate()
                .alpha(OPACITIES[opacityLevel])
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(140)
                .start();
        }
        isExpanded = true;
        applySmartWebScaling(true);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        hideKeyboardAndDefocus();
        showTrashZone(false);
        try { if (bubbleView != null && bubbleView.getParent() != null) wm.removeView(bubbleView); } catch (Exception ignored) {}
        try { if (windowView != null && windowView.getParent() != null) wm.removeView(windowView); } catch (Exception ignored) {}
        if (overlayWebView != null) {
            overlayWebView.loadUrl("about:blank");
            overlayWebView.destroy();
            overlayWebView = null;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
