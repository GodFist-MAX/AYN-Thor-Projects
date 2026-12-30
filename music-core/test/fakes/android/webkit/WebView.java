package android.webkit;

import android.content.Context;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Remembers what was done with it, one line each. */
public class WebView extends View {
    public final List<String> done = new ArrayList<>();
    public final Map<String, Object> bridges = new HashMap<>();
    public WebViewClient client = new WebViewClient();
    public String page;
    private final WebSettings settings = new WebSettings();

    public WebView(Context context) {
        super(context);
    }

    public WebSettings getSettings() {
        return settings;
    }

    public void setWebViewClient(WebViewClient client) {
        this.client = client;
    }

    public void setWebChromeClient(WebChromeClient client) {
    }

    public void addJavascriptInterface(Object bridge, String name) {
        bridges.put(name, bridge);
    }

    public void removeJavascriptInterface(String name) {
        bridges.remove(name);
        done.add("remove " + name);
    }

    public void loadDataWithBaseURL(String base, String data, String type, String encoding, String history) {
        page = data;
        done.add("page " + base + " " + type + " " + encoding);
    }

    public void loadUrl(String url) {
        page = null;
        done.add("url " + url);
    }

    public void evaluateJavascript(String code, ValueCallback<String> result) {
        done.add("js " + code);
    }

    public void onPause() {
        done.add("pause");
    }

    public void onResume() {
        done.add("resume");
    }
}
