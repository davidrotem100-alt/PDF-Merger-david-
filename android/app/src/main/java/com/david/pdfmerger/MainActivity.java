package com.david.pdfmerger;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.Scope;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int PICK = 1, SAVE = 2, GOOGLE = 3;
    private static final String DRIVE = "https://www.googleapis.com/auth/drive.appdata";
    private WebView web;
    private ValueCallback<Uri[]> pickCallback;
    private byte[] pending;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pickCallback != null) pickCallback.onReceiveValue(null);
                pickCallback = cb;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                /* offer the kind of file the page asked for: PDF files or pictures */
                String type = "application/pdf";
                String[] accept = p.getAcceptTypes();
                if (accept != null) for (String a : accept) if (a != null && a.startsWith("image/")) type = "image/*";
                    else if (a != null && a.contains("json")) type = "*/*"; /* stamp files: phones do not always know the json type */
                i.setType(type);
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try { startActivityForResult(i, PICK); }
                catch (Exception e) { pickCallback = null; return false; }
                return true;
            }
        });
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
    }

    /* ---- Google sign-in: a permission for the app's own hidden Drive folder only ---- */
    private void askGoogle(boolean interactive) {
        AuthorizationRequest req = AuthorizationRequest.builder().setRequestedScopes(Arrays.asList(
            new Scope(DRIVE), new Scope("https://www.googleapis.com/auth/userinfo.email"))).build();
        Identity.getAuthorizationClient(this).authorize(req)
            .addOnSuccessListener(r -> {
                if (!r.hasResolution()) { sendResult(r); return; }
                if (!interactive || r.getPendingIntent() == null) { sendToken(null, "auth"); return; }
                try { startIntentSenderForResult(r.getPendingIntent().getIntentSender(), GOOGLE, null, 0, 0, 0); }
                catch (Exception e) { sendToken(null, "ui: " + e.getMessage()); }
            })
            .addOnFailureListener(e -> sendToken(null, (e instanceof ApiException ? ((ApiException) e).getStatusCode() + ": " : "") + e.getMessage()));
    }
    private void sendResult(AuthorizationResult r) {
        if (r.getGrantedScopes().contains(DRIVE)) sendToken(r.getAccessToken(), null); else sendToken(null, "no_scope");
    }
    private void sendToken(String token, String why) {
        web.evaluateJavascript("window.onGoogleToken&&onGoogleToken(" + JSONObject.quote(token == null ? "" : token) + ","
            + JSONObject.quote(why == null ? "" : why) + ")", null);
    }

    private void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }

    class Bridge {
        @JavascriptInterface public void copy(String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("PDF", text));
                toast("הטקסט הועתק");
            });
        }
        @JavascriptInterface public void shareText(String text) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, text);
            runOnUiThread(() -> startActivity(Intent.createChooser(i, "שיתוף")));
        }
        @JavascriptInterface public void googleToken(boolean interactive) { runOnUiThread(() -> askGoogle(interactive)); }
        @JavascriptInterface public void save(String name, String b64) { saveAs(name, b64, "application/pdf"); }
        @JavascriptInterface public void saveAs(String name, String b64, String mime) {
            pending = Base64.decode(b64, Base64.DEFAULT);
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(mime);
                i.putExtra(Intent.EXTRA_TITLE, name);
                startActivityForResult(i, SAVE);
            });
        }
        @JavascriptInterface public void share(String name, String b64) {
            try {
                File dir = new File(getCacheDir(), "share");
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) f.delete();
                dir.mkdirs();
                String safe = name.replaceAll("[/\\\\]", "_");
                File f = new File(dir, safe);
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(Base64.decode(b64, Base64.DEFAULT)); }
                Uri uri = new Uri.Builder().scheme("content").authority("com.david.pdfmerger.share").appendPath(safe).build();
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("application/pdf");
                i.putExtra(Intent.EXTRA_STREAM, uri);
                i.setClipData(ClipData.newRawUri(safe, uri));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> startActivity(Intent.createChooser(i, "שיתוף")));
            } catch (Exception e) {
                runOnUiThread(() -> toast("השיתוף נכשל"));
            }
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK) {
            Uri[] out = null;
            if (res == RESULT_OK && data != null) {
                ClipData c = data.getClipData();
                if (c != null) {
                    out = new Uri[c.getItemCount()];
                    for (int k = 0; k < out.length; k++) out[k] = c.getItemAt(k).getUri();
                } else if (data.getData() != null) out = new Uri[]{data.getData()};
            }
            if (pickCallback != null) pickCallback.onReceiveValue(out);
            pickCallback = null;
        } else if (req == GOOGLE) {
            try { sendResult(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data)); }
            catch (ApiException e) { sendToken(null, e.getStatusCode() + ": " + e.getMessage()); }
            catch (Exception e) { sendToken(null, "closed"); }
        } else if (req == SAVE) {
            if (res == RESULT_OK && data != null && data.getData() != null && pending != null) {
                try (OutputStream o = getContentResolver().openOutputStream(data.getData())) {
                    o.write(pending);
                    toast("הקובץ נשמר");
                } catch (Exception e) { toast("השמירה נכשלה"); }
            }
            pending = null;
        }
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
