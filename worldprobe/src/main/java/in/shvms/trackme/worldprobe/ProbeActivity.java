package in.shvms.trackme.worldprobe;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * TASK-453 bake-off probe: the 1.9.8 World prototype in a plain WebView, the way the app will host it.
 *
 * <p>Opens {@code assets/world/index.html#bench}, which runs the prototype's own TMBENCH routine
 * (Low, Medium, High; about 70 s). Every console line goes to logcat under the tag {@code TMBENCH},
 * so the result is read with {@code adb logcat -s TMBENCH}. The screen stays on through the window
 * flag, so no system setting changes. Pass {@code --es url <url>} to load another page.
 */
public final class ProbeActivity extends Activity {
    private static final String TAG = "TMBENCH";
    private static final String DEFAULT_URL = "file:///android_asset/world/index.html#bench";

    private long createdAt;
    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        createdAt = SystemClock.elapsedRealtime();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(true);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.i(TAG, message.messageLevel() + " " + message.message());
                return true;
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                Log.i(TAG, "probe pageFinishedMs=" + (SystemClock.elapsedRealtime() - createdAt));
            }
        });
        setContentView(webView);

        String url = getIntent().getStringExtra("url");
        webView.loadUrl(url != null ? url : DEFAULT_URL);
        Log.i(TAG, "probe loading " + (url != null ? url : DEFAULT_URL));
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.i(TAG, "probe onPause");
        webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.i(TAG, "probe onResume");
        webView.onResume();
    }

    @Override
    protected void onDestroy() {
        webView.destroy();
        super.onDestroy();
    }
}
