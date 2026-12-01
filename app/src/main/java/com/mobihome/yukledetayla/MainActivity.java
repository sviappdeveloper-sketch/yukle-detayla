package com.mobihome.yukledetayla;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.view.Gravity;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GoogleAuthProvider;
import com.google.firebase.auth.OAuthProvider;
import com.google.firebase.auth.UserInfo;

import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 1001;
    private static final int REQ_CAMERA = 1002;
    private static final int REQ_NOTIF = 1003;

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private Uri cameraUri;
    private InterstitialAd interstitial;
    private FrameLayout bantKutu;   // alt bant (banner) reklam alanı, hep en altta
    private AdView bant;
    private boolean bantVar;   // bant reklam yüklendi mi
    private final Executor bg = Executors.newSingleThreadExecutor();
    private boolean pendingDelete = false;
    private boolean adsStarted = false;
    private ConsentInformation consent;
    private String pendingOpen = "";
    private boolean pageLoaded = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        // Sayfa üstte, alt bant reklam en altta (reklam yüklenene kadar yer kaplamaz).
        LinearLayout kok = new LinearLayout(this);
        kok.setOrientation(LinearLayout.VERTICAL);
        kok.setBackgroundColor(getResources().getColor(R.color.bg, getTheme()));
        kok.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        bantKutu = new FrameLayout(this);
        bantKutu.setBackgroundColor(getResources().getColor(R.color.bg, getTheme()));
        kok.addView(bantKutu, new LinearLayout.LayoutParams(-1, -2));
        if (android.os.Build.VERSION.SDK_INT >= 35) kok.setOnApplyWindowInsetsListener((v, ins) -> {
            // Android 15+ kenardan kenara çizer: bant, alt gezinme çubuğunun üstünde dursun
            android.graphics.Insets i = ins.getInsets(android.view.WindowInsets.Type.systemBars());
            bantKutu.setPadding(0, 0, 0, bantVar ? i.bottom : 0);
            return ins;
        });
        setContentView(kok);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);

        web.addJavascriptInterface(new Bridge(), "Android");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String scheme = u.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                String[] accept = params.getAcceptTypes();
                boolean wantsImage = false, wantsPdf = false;
                if (accept != null) for (String a : accept) {
                    if (a == null) continue;
                    if (a.startsWith("image")) wantsImage = true;
                    if (a.contains("pdf")) wantsPdf = true;
                }
                if (params.isCaptureEnabled() && wantsImage && openCamera()) return true;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(wantsPdf ? "application/pdf" : wantsImage ? "image/*" : "*/*");
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(i, wantsPdf ? "PDF seç" : "Fotoğraf seç"), REQ_FILE);
                } catch (ActivityNotFoundException e) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        // Reklamlar: önce (AB/Birleşik Krallık'ta) izin formu, sonra AdMob
        try {
            consent = UserMessagingPlatform.getConsentInformation(this);
            consent.requestConsentInfoUpdate(this, new ConsentRequestParameters.Builder().build(),
                    () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(this, err -> startAds()),
                    err -> startAds());
            if (consent.canRequestAds()) startAds();
        } catch (Throwable t) {
            startAds();
        }

        // Apple girişi yarıda kaldıysa sonucu al
        try {
            FirebaseAuth auth = FirebaseAuth.getInstance();
            if (auth.getPendingAuthResult() != null) {
                auth.getPendingAuthResult()
                        .addOnSuccessListener(r -> sendUser(r.getUser(), "Apple"))
                        .addOnFailureListener(e -> sendError("Apple girişi tamamlanamadı."));
            }
        } catch (Throwable ignored) {}

        registerBack();
        Reminders.createChannel(this);
        handleOpenIntent(getIntent());
        web.loadUrl("file:///android_asset/index.html");
    }

    // ===================== Giriş =====================
    private FirebaseAuth auth() {
        try { return FirebaseAuth.getInstance(); } catch (Throwable t) { return null; }
    }

    private void signInGoogle() {
        FirebaseAuth auth = auth();
        int resId = getResources().getIdentifier("default_web_client_id", "string", getPackageName());
        if (auth == null || resId == 0) { sendError("Giriş sistemi henüz ayarlanmadı (Firebase)."); return; }
        GetSignInWithGoogleOption option = new GetSignInWithGoogleOption.Builder(getString(resId)).build();
        GetCredentialRequest request = new GetCredentialRequest.Builder().addCredentialOption(option).build();
        CredentialManager cm = CredentialManager.create(this);
        cm.getCredentialAsync(this, request, new CancellationSignal(), bg,
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse response) {
                        Credential c = response.getCredential();
                        if (c instanceof CustomCredential && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) {
                            try {
                                GoogleIdTokenCredential g = GoogleIdTokenCredential.createFrom(c.getData());
                                AuthCredential ac = GoogleAuthProvider.getCredential(g.getIdToken(), null);
                                runOnUiThread(() -> {
                                    FirebaseUser cu = auth.getCurrentUser();
                                    if (pendingDelete && cu != null) {
                                        cu.reauthenticate(ac)
                                                .addOnSuccessListener(v -> deleteNow())
                                                .addOnFailureListener(e -> { pendingDelete = false; sendDeleted(false, e.getMessage()); });
                                        return;
                                    }
                                    auth.signInWithCredential(ac)
                                            .addOnSuccessListener(r -> sendUser(r.getUser(), "Google"))
                                            .addOnFailureListener(e -> sendError("Google girişi başarısız: " + e.getMessage()));
                                });
                            } catch (Exception e) {
                                sendError("Google girişi okunamadı.");
                            }
                        } else {
                            sendError("Beklenmeyen giriş türü.");
                        }
                    }

                    @Override
                    public void onError(@NonNull GetCredentialException e) {
                        if (pendingDelete) { pendingDelete = false; sendDeleted(false, "Doğrulama iptal edildi."); return; }
                        if (e instanceof GetCredentialCancellationException) sendError("Giriş iptal edildi.");
                        else sendError("Google girişi yapılamadı: " + e.getMessage());
                    }
                });
    }

    private void signInApple() {
        FirebaseAuth auth = auth();
        if (auth == null) { sendError("Giriş sistemi henüz ayarlanmadı (Firebase)."); return; }
        OAuthProvider.Builder pb = OAuthProvider.newBuilder("apple.com");
        pb.setScopes(Arrays.asList("email", "name"));
        pb.addCustomParameter("locale", "tr");
        auth.startActivityForSignInWithProvider(this, pb.build())
                .addOnSuccessListener(r -> sendUser(r.getUser(), "Apple"))
                .addOnFailureListener(e -> sendError("Apple girişi yapılamadı: " + e.getMessage()));
    }

    // ===================== E-posta ve şifre =====================
    private void emailAuth(String kind, String email, String pass) {
        FirebaseAuth a = auth();
        if (a == null) { sendError("Giriş sistemi henüz ayarlanmadı (Firebase)."); return; }
        if ("forgot".equals(kind)) {
            a.sendPasswordResetEmail(email)
                    .addOnSuccessListener(v -> sendReset(true, null))
                    .addOnFailureListener(e -> sendReset(false, emailErr(e)));
            return;
        }
        if ("up".equals(kind)) {
            a.createUserWithEmailAndPassword(email, pass)
                    .addOnSuccessListener(r -> sendUser(r.getUser(), "E-posta"))
                    .addOnFailureListener(e -> sendError(emailErr(e)));
        } else {
            a.signInWithEmailAndPassword(email, pass)
                    .addOnSuccessListener(r -> sendUser(r.getUser(), "E-posta"))
                    .addOnFailureListener(e -> sendError(emailErr(e)));
        }
    }

    private String emailErr(Exception e) {
        String code = e instanceof FirebaseAuthException ? ((FirebaseAuthException) e).getErrorCode() : e.getClass().getSimpleName();
        switch (code) {
            case "ERROR_INVALID_EMAIL": return "Geçerli bir e-posta yaz.";
            case "ERROR_WEAK_PASSWORD": return "Şifre en az 6 karakter olmalı.";
            case "ERROR_EMAIL_ALREADY_IN_USE":
            case "ERROR_CREDENTIAL_ALREADY_IN_USE": return "Bu e-posta ile zaten üyelik var. Giriş yap.";
            case "ERROR_WRONG_PASSWORD":
            case "ERROR_USER_NOT_FOUND":
            case "ERROR_INVALID_CREDENTIAL":
            case "ERROR_INVALID_LOGIN_CREDENTIALS": return "E-posta ya da şifre hatalı.";
            case "ERROR_OPERATION_NOT_ALLOWED": return "E-posta ile giriş şu an kapalı.";
            case "FirebaseTooManyRequestsException": return "Çok fazla deneme. Biraz sonra tekrar dene.";
            case "FirebaseNetworkException": return "İnternet bağlantını kontrol et.";
            default: return "İşlem yapılamadı. Tekrar dene. (" + code + ")";
        }
    }

    private void sendReset(boolean ok, String err) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", ok);
            if (!ok) o.put("error", err == null ? "İşlem yapılamadı." : err);
            js("window.onNativeReset && window.onNativeReset(" + JSONObject.quote(o.toString()) + ")");
        } catch (Exception ignored) {}
    }

    // ===================== Hesap silme =====================
    private void deleteAccount() {
        FirebaseAuth a = auth();
        FirebaseUser u = a == null ? null : a.getCurrentUser();
        if (u == null) { sendDeleted(true, null); return; }
        u.delete()
                .addOnSuccessListener(v -> afterDeleted())
                .addOnFailureListener(e -> {
                    if (e instanceof FirebaseAuthRecentLoginRequiredException) {
                        pendingDelete = true;
                        boolean apple = false;
                        for (UserInfo info : u.getProviderData()) if ("apple.com".equals(info.getProviderId())) apple = true;
                        if (apple) {
                            OAuthProvider.Builder pb = OAuthProvider.newBuilder("apple.com");
                            u.startActivityForReauthenticateWithProvider(this, pb.build())
                                    .addOnSuccessListener(r -> deleteNow())
                                    .addOnFailureListener(err -> { pendingDelete = false; sendDeleted(false, err.getMessage()); });
                        } else {
                            boolean google = false;
                            for (UserInfo info : u.getProviderData()) if ("google.com".equals(info.getProviderId())) google = true;
                            if (google) signInGoogle();
                            else { pendingDelete = false; sendDeleted(false, "Güvenlik için çıkış yapıp yeniden giriş yap, sonra hesabını tekrar sil."); }
                        }
                    } else {
                        sendDeleted(false, e.getMessage());
                    }
                });
    }

    private void deleteNow() {
        FirebaseAuth a = auth();
        FirebaseUser u = a == null ? null : a.getCurrentUser();
        pendingDelete = false;
        if (u == null) { afterDeleted(); return; }
        u.delete().addOnSuccessListener(v -> afterDeleted())
                .addOnFailureListener(e -> sendDeleted(false, e.getMessage()));
    }

    private void afterDeleted() {
        FirebaseAuth a = auth();
        if (a != null) a.signOut();
        try { CredentialManager.create(this).clearCredentialStateAsync(
                new androidx.credentials.ClearCredentialStateRequest(), new CancellationSignal(), bg,
                new CredentialManagerCallback<Void, androidx.credentials.exceptions.ClearCredentialException>() {
                    @Override public void onResult(Void v) {}
                    @Override public void onError(@NonNull androidx.credentials.exceptions.ClearCredentialException e) {}
                }); } catch (Throwable ignored) {}
        sendDeleted(true, null);
    }

    private void sendDeleted(boolean ok, String err) {
        try {
            JSONObject o = new JSONObject();
            o.put("ok", ok);
            if (!ok) o.put("error", err == null ? "Hesap silinemedi." : err);
            js("window.onNativeDeleted && window.onNativeDeleted(" + JSONObject.quote(o.toString()) + ")");
        } catch (Exception ignored) {}
    }

    private String userJson(FirebaseUser u, String provider) {
        if (u == null) return "";
        try {
            JSONObject o = new JSONObject();
            o.put("uid", u.getUid());
            String name = u.getDisplayName();
            String email = u.getEmail();
            if (provider == null) {
                provider = "";
                for (UserInfo info : u.getProviderData()) {
                    if ("password".equals(info.getProviderId()) && provider.isEmpty()) provider = "E-posta";
                    if ("google.com".equals(info.getProviderId())) provider = "Google";
                    if ("apple.com".equals(info.getProviderId())) provider = "Apple";
                    if ((name == null || name.isEmpty()) && info.getDisplayName() != null) name = info.getDisplayName();
                    if ((email == null || email.isEmpty()) && info.getEmail() != null) email = info.getEmail();
                }
            }
            o.put("name", name == null || name.isEmpty() ? (email != null ? email.split("@")[0] : "Kullanıcı") : name);
            o.put("email", email == null ? "" : email);
            o.put("photo", u.getPhotoUrl() == null ? "" : u.getPhotoUrl().toString());
            o.put("provider", provider);
            return o.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void sendUser(FirebaseUser u, String provider) {
        String json = userJson(u, provider);
        js("window.onNativeAuth && window.onNativeAuth(" + JSONObject.quote(json) + ")");
    }

    private void sendError(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("error", msg);
            js("window.onNativeAuth && window.onNativeAuth(" + JSONObject.quote(o.toString()) + ")");
        } catch (Exception ignored) {}
    }

    private void js(String code) {
        runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    // ===================== Reklam =====================
    private void startAds() {
        runOnUiThread(() -> {
            if (adsStarted) return;
            if (consent != null && !consent.canRequestAds()) return;
            adsStarted = true;
            try { MobileAds.initialize(this, status -> { loadInterstitial(); loadBant(); }); } catch (Throwable ignored) {}
        });
    }

    private void loadInterstitial() {
        runOnUiThread(() -> {
            try {
                InterstitialAd.load(this, BuildConfig.ADMOB_INTERSTITIAL_ID, new AdRequest.Builder().build(),
                        new InterstitialAdLoadCallback() {
                            @Override public void onAdLoaded(@NonNull InterstitialAd ad) { interstitial = ad; }
                            @Override public void onAdFailedToLoad(@NonNull LoadAdError e) { interstitial = null; }
                        });
            } catch (Throwable ignored) {}
        });
    }

    // Tam ekran reklam yalnızca sayfa isteyince (belge oluşturma, yeni özet/test üretme, PDF/görsel paylaşma).
    // Sonra sayfaya reklamBitti(1|0) bildirilir: 1 = gösterildi ve kapandı, 0 = hazır reklam yoktu.
    private void showInterstitial() {
        runOnUiThread(() -> {
            if (interstitial == null) { loadInterstitial(); js("window.reklamBitti&&reklamBitti(0)"); return; }
            InterstitialAd ad = interstitial;
            interstitial = null;
            ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                @Override public void onAdDismissedFullScreenContent() { loadInterstitial(); js("window.reklamBitti&&reklamBitti(1)"); }
                @Override public void onAdFailedToShowFullScreenContent(@NonNull AdError e) { loadInterstitial(); js("window.reklamBitti&&reklamBitti(0)"); }
            });
            ad.show(this);
        });
    }

    // Alt bant: ekran genişliğine uyan (anchored adaptive) banner, uygulama açık olduğu sürece hep görünür
    private void loadBant() {
        runOnUiThread(() -> {
            if (bant != null || isFinishing() || BuildConfig.ADMOB_BANNER_ID.isEmpty()) return;
            try {
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                bant = new AdView(this);
                bant.setAdUnitId(BuildConfig.ADMOB_BANNER_ID);
                bant.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this, (int) (dm.widthPixels / dm.density)));
                bant.setAdListener(new AdListener() {
                    @Override public void onAdLoaded() { bantVar = true; bantKutu.requestApplyInsets(); }
                    @Override public void onAdFailedToLoad(@NonNull LoadAdError e) {
                        web.postDelayed(() -> { if (bant != null && !isFinishing()) bant.loadAd(new AdRequest.Builder().build()); }, 60000);
                    }
                });
                bantKutu.addView(bant, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL));
                bant.loadAd(new AdRequest.Builder().build());
            } catch (Throwable ignored) {}
        });
    }

    // ===================== Paylaşım =====================
    private void shareImage(String b64, String text) {
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            File dir = new File(getCacheDir(), "share");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "yukle-detayla-soru.png");
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            if (text != null && !text.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, text);
            send.setClipData(ClipData.newRawUri("", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> startActivity(Intent.createChooser(send, "Soruyu paylaş")));
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "Paylaşılamadı", Toast.LENGTH_SHORT).show());
        }
    }

    private void shareFile(String b64, String mime, String name, String text) {
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            File dir = new File(getCacheDir(), "share");
            if (!dir.exists()) dir.mkdirs();
            String safe = (name == null || name.isEmpty()) ? "yukle-detayla.pdf" : name.replaceAll("[^\\p{L}\\p{N}._-]", "-");
            File f = new File(dir, safe);
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mime == null || mime.isEmpty() ? "application/pdf" : mime);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            if (text != null && !text.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, text);
            send.setClipData(ClipData.newRawUri("", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> startActivity(Intent.createChooser(send, "Testi paylaş")));
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "Paylaşılamadı", Toast.LENGTH_SHORT).show());
        }
    }

    private void shareText(String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        runOnUiThread(() -> startActivity(Intent.createChooser(send, "Paylaş")));
    }

    // ===================== JavaScript köprüsü =====================
    private class Bridge {
        @JavascriptInterface public void signIn(String provider) {
            runOnUiThread(() -> { if ("apple".equals(provider)) signInApple(); else signInGoogle(); });
        }
        @JavascriptInterface public void signOut() {
            FirebaseAuth a = auth();
            if (a != null) a.signOut();
            try { CredentialManager.create(MainActivity.this).clearCredentialStateAsync(
                    new androidx.credentials.ClearCredentialStateRequest(), new CancellationSignal(), bg,
                    new CredentialManagerCallback<Void, androidx.credentials.exceptions.ClearCredentialException>() {
                        @Override public void onResult(Void v) {}
                        @Override public void onError(@NonNull androidx.credentials.exceptions.ClearCredentialException e) {}
                    }); } catch (Throwable ignored) {}
        }
        @JavascriptInterface public String getUser() {
            FirebaseAuth a = auth();
            return a == null ? "" : userJson(a.getCurrentUser(), null);
        }
        // Yapay zekâ sunucusu için Firebase giriş anahtarı (ID token); sonuç window.__ydTok(id, token) ile döner.
        @JavascriptInterface public void getIdToken(String id) {
            final String cb = org.json.JSONObject.quote(id == null ? "" : id);
            FirebaseAuth a = auth();
            com.google.firebase.auth.FirebaseUser u = a == null ? null : a.getCurrentUser();
            if (u == null) { js("window.__ydTok&&window.__ydTok(" + cb + ",'')"); return; }
            u.getIdToken(false).addOnCompleteListener(t -> {
                String tok = t.isSuccessful() && t.getResult() != null && t.getResult().getToken() != null ? t.getResult().getToken() : "";
                js("window.__ydTok&&window.__ydTok(" + cb + "," + org.json.JSONObject.quote(tok) + ")");
            });
        }
        @JavascriptInterface public void showInterstitial() { MainActivity.this.showInterstitial(); }
        @JavascriptInterface public void deleteAccount() { runOnUiThread(MainActivity.this::deleteAccount); }
        @JavascriptInterface public void emailAuth(String kind, String email, String pass) {
            runOnUiThread(() -> MainActivity.this.emailAuth(kind, email, pass));
        }
        @JavascriptInterface public void setReminders(String json) { Reminders.save(MainActivity.this, json); }
        @JavascriptInterface public void notifCheck() { runOnUiThread(MainActivity.this::sendNotif); }
        @JavascriptInterface public void notifRequest() { runOnUiThread(MainActivity.this::requestNotif); }
        @JavascriptInterface public void openNotifSettings() { runOnUiThread(MainActivity.this::openNotifSettings); }
        @JavascriptInterface public String takeOpen() { String o = pendingOpen; pendingOpen = ""; return o == null ? "" : o; }
        @JavascriptInterface public void exitApp() { runOnUiThread(MainActivity.this::finish); }
        @JavascriptInterface public void shareImage(String b64, String text) { MainActivity.this.shareImage(b64, text); }
        @JavascriptInterface public void shareText(String text) { MainActivity.this.shareText(text); }
        @JavascriptInterface public void shareFile(String b64, String mime, String name, String text) { MainActivity.this.shareFile(b64, mime, name, text); }
    }

    // ===================== Dosya / kamera =====================
    private boolean openCamera() {
        try {
            File dir = new File(getCacheDir(), "camera");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "sayfa_" + System.currentTimeMillis() + ".jpg");
            cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cam.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(cam, REQ_CAMERA);
            return true;
        } catch (Exception e) {
            cameraUri = null;
            return false;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (fileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK) {
            if (requestCode == REQ_CAMERA) {
                if (cameraUri != null) result = new Uri[]{cameraUri};
            } else if (requestCode == REQ_FILE && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    result = new Uri[clip.getItemCount()];
                    for (int k = 0; k < clip.getItemCount(); k++) result[k] = clip.getItemAt(k).getUri();
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
        cameraUri = null;
    }

    // ===================== Bildirimler (çalışma planı) =====================
    private void handleOpenIntent(Intent i) {
        if (i == null) return;
        String o = i.getStringExtra("open");
        if (o != null && !o.isEmpty()) {
            pendingOpen = o;
            i.removeExtra("open");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenIntent(intent);
        if (pageLoaded && !pendingOpen.isEmpty()) {
            String o = pendingOpen;
            pendingOpen = "";
            js("window.onNativeOpen && window.onNativeOpen(" + JSONObject.quote(o) + ")");
        }
    }

    private String notifStatus() {
        if (Reminders.canNotify(this)) return "granted";
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            boolean asked = getSharedPreferences("yd_reminders", MODE_PRIVATE).getBoolean("asked", false);
            if (!asked || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)) return "default";
        }
        return "denied";
    }

    private void sendNotif() {
        js("window.onNativeNotif && window.onNativeNotif(" + JSONObject.quote(notifStatus()) + ")");
    }

    private void requestNotif() {
        if (Reminders.canNotify(this)) { sendNotif(); return; }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && "default".equals(notifStatus())) {
            getSharedPreferences("yd_reminders", MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        sendNotif();   // kalıcı olarak kapalıysa web tarafı "ayarları aç" düğmesini gösterir
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            Reminders.scheduleNext(this);
            sendNotif();
        }
    }

    private void openNotifSettings() {
        try {
            Intent i;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            } else {
                i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            }
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Ayarlar açılamadı", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onPause() {
        if (bant != null) bant.pause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bant != null) bant.resume();
        if (pageLoaded) sendNotif();   // kullanıcı ayarlardan izni değiştirip döndüyse
    }

    // ===================== Geri tuşu =====================
    // Geri tuşu/hareketi web tarafına (window.appBack) sorulur: bir önceki ekrana, sonunda ana menüye döner.
    // Ana menüde "Çıkmak istiyor musun?" sorulur; uygulama yalnızca "Evet" ile kapanır (exitApp).
    // Android 13+ (ve hedef API 36) için OnBackInvokedCallback, eski sürümler için onBackPressed kullanılır.
    private boolean backBusy = false;

    private void registerBack() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }
    }

    private void handleBack() {
        if (web == null) { finish(); return; }
        if (backBusy) return;
        backBusy = true;
        web.evaluateJavascript("(function(){try{return (window.appBack && window.appBack()) ? 'y' : 'n';}catch(e){return 'n';}})()", value -> {
            backBusy = false;
            if (value == null || !value.contains("y")) finish();
        });
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        handleBack();
    }
}
