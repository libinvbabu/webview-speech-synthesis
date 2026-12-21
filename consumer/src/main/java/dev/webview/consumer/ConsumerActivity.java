package dev.webview.consumer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import dev.webview.speech.WebViewSpeechSynthesis;
import java.util.Collections;

/** Compile and shrink the public Java API with only the local Maven dependency. */
public final class ConsumerActivity extends Activity {
    private WebView view;
    private WebViewSpeechSynthesis.Handle speech;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        view = new WebView(this);
        view.getSettings().setJavaScriptEnabled(true);
        WebViewSpeechSynthesis.Installation result = WebViewSpeechSynthesis.install(
            view, Collections.singleton("https://appassets.androidplatform.net"));
        speech = result.getHandle();
        view.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, Bitmap icon) {
                if (speech != null) speech.onPageStarted();
            }
            @Override public void onPageCommitVisible(WebView v, String url) {
                if (speech != null) speech.onPageCommitVisible();
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                dispose();
                return true;
            }
        });
        setContentView(view);
        view.loadDataWithBaseURL("https://appassets.androidplatform.net/",
            "<p>Local consumer</p>", "text/html", "UTF-8", null);
    }

    public void navigateBack() {
        if (view != null && view.canGoBack()) {
            if (speech != null) speech.stop();
            view.goBack();
        }
    }

    public void approveInForeground() {
        if (speech != null) speech.setForeground(true);
    }

    @Override protected void onPause() {
        if (speech != null) speech.setForeground(false);
        super.onPause();
    }

    private void dispose() {
        if (speech != null) speech.close();
        speech = null;
        if (view != null) {
            setContentView(new android.view.View(this));
            view.destroy();
            view = null;
        }
    }

    @Override protected void onDestroy() {
        dispose();
        super.onDestroy();
    }
}
