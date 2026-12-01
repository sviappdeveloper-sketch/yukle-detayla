import UIKit
import WebKit
import AuthenticationServices
import CryptoKit
import AppTrackingTransparency
import FirebaseCore
import FirebaseAuth
import GoogleSignIn
import GoogleMobileAds
import UserMessagingPlatform
import UserNotifications

// =====================================================================
// Yükle Detayla iOS kabuğu
// Web uygulaması (public/ klasörü) "yukle://app/" adresinden açılır.
// Web tarafı Android ile aynı köprüyü (window.Android) kullanır; burada
// aynı adla bir JavaScript katmanı enjekte edilir ve mesajlar "yd" kanalından gelir.
// =====================================================================
final class AppViewController: UIViewController {
  static let scheme = "yukle"
  private var web: WKWebView!

  // reklam: altta her zaman alt bant (banner); tam ekran reklam yalnızca web tarafı isteyince
  // (belge oluşturma, yeni özet/test üretme, PDF/görsel paylaşma). Sonra sayfaya reklamBitti(1|0) bildirilir.
  private var adsStarted = false, askedConsent = false
  private var bant: BannerView?
  private let bantKutu = UIView()
  private var bantYukseklik: NSLayoutConstraint!
  private var inter: InterstitialAd?
  private var interLoading = false
  static var adsReady: Bool {
    let id = (Bundle.main.object(forInfoDictionaryKey: "GADApplicationIdentifier") as? String) ?? ""
    return id.hasPrefix("ca-app-pub-") && !id.contains("3940256099942544")
  }

  // giriş
  private enum Pending { case none, signIn, deleteAccount }
  private var pending: Pending = .none
  private var currentNonce: String?
  // Apple girişi: denetleyici istek bitene kadar tutulur; pencere hiç açılmadan "iptal" dönerse bir kez yeniden denenir
  private var appleController: ASAuthorizationController?
  private var appleStartedAt = Date.distantPast
  private var appleRetried = false

  // bildirim (çalışma planı): bildirime dokununca açılacak ekran
  private var pendingOpen = ""
  private var pageLoaded = false

  override var preferredStatusBarStyle: UIStatusBarStyle { .default }

  override func viewDidLoad() {
    super.viewDidLoad()
    view.backgroundColor = UIColor(named: "LaunchBG")

    let cfg = WKWebViewConfiguration()
    if let root = Bundle.main.url(forResource: "public", withExtension: nil) {
      cfg.setURLSchemeHandler(BundleSchemeHandler(root: root), forURLScheme: Self.scheme)
    }
    cfg.websiteDataStore = .default()
    cfg.userContentController.add(WeakMessageHandler(self), name: "yd")
    cfg.userContentController.addUserScript(WKUserScript(source: Self.bridgeJS(user: userJSON()),
                                                         injectionTime: .atDocumentStart, forMainFrameOnly: true))

    web = WKWebView(frame: view.bounds, configuration: cfg)
    web.translatesAutoresizingMaskIntoConstraints = false
    web.isOpaque = false
    web.backgroundColor = UIColor(named: "LaunchBG")
    web.scrollView.backgroundColor = UIColor(named: "LaunchBG")
    web.scrollView.contentInsetAdjustmentBehavior = .never
    web.allowsLinkPreview = false
    web.navigationDelegate = self
    web.uiDelegate = self
    view.addSubview(web)
    // alt bant reklam alanı: sayfanın altında, ana ekran çizgisinin hemen üstünde; reklam gelene kadar yüksekliği 0
    bantKutu.translatesAutoresizingMaskIntoConstraints = false
    bantKutu.backgroundColor = UIColor(named: "LaunchBG")
    view.addSubview(bantKutu)
    bantYukseklik = bantKutu.heightAnchor.constraint(equalToConstant: 0)
    NSLayoutConstraint.activate([
      web.topAnchor.constraint(equalTo: view.topAnchor),
      web.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      web.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      web.bottomAnchor.constraint(equalTo: bantKutu.topAnchor),
      bantKutu.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      bantKutu.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      bantKutu.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor),
      bantYukseklik,
    ])
    UNUserNotificationCenter.current().delegate = self
    web.load(URLRequest(url: URL(string: "\(Self.scheme)://app/index.html")!))
  }

  // window.Android ile aynı arayüz (Android kabuğuyla birebir)
  static func bridgeJS(user: String) -> String {
    let u = jsString(user)
    return """
    (function(){
      window.__YD_USER = \(u);
      function post(m){ try{ window.webkit.messageHandlers.yd.postMessage(m); }catch(e){} }
      window.Android = {
        signIn: function(p){ post({a:'signIn', p:String(p)}); },
        signOut: function(){ window.__YD_USER=''; post({a:'signOut'}); },
        getUser: function(){ return window.__YD_USER || ''; },
        deleteAccount: function(){ post({a:'deleteAccount'}); },
        emailAuth: function(k, e, p){ post({a:'emailAuth', k:String(k), e:String(e), p:String(p||'')}); },
        showInterstitial: function(){ post({a:'ad'}); },
        getIdToken: function(i){ post({a:'idToken', i:String(i)}); },
        shareImage: function(b, t){ post({a:'shareImage', b:String(b), t:String(t||'')}); },
        shareText: function(t){ post({a:'shareText', t:String(t||'')}); },
        shareFile: function(b, m, n, t){ post({a:'shareFile', b:String(b), m:String(m||''), n:String(n||''), t:String(t||'')}); },
        setReminders: function(j){ post({a:'setReminders', j:String(j||'')}); },
        notifCheck: function(){ post({a:'notifCheck'}); },
        notifRequest: function(){ post({a:'notifRequest'}); },
        openNotifSettings: function(){ post({a:'notifSettings'}); },
        takeOpen: function(){ return ''; }
      };
    })();
    """
  }

  static func jsString(_ s: String) -> String {
    let data = try? JSONSerialization.data(withJSONObject: [s], options: [])
    let arr = data.flatMap { String(data: $0, encoding: .utf8) } ?? "[\"\"]"
    return String(arr.dropFirst().dropLast())
  }

  private func js(_ code: String) {
    DispatchQueue.main.async { self.web.evaluateJavaScript(code, completionHandler: nil) }
  }

  // ---------------- köprü mesajları ----------------
  fileprivate func handle(_ body: [String: Any]) {
    switch body["a"] as? String ?? "" {
    case "signIn":
      pending = .signIn
      if (body["p"] as? String) == "apple" { startApple() } else { startGoogle() }
    case "signOut":
      try? Auth.auth().signOut()
      GIDSignIn.sharedInstance.signOut()
    case "deleteAccount":
      deleteAccount()
    case "emailAuth":
      emailAuth(kind: body["k"] as? String ?? "in", email: body["e"] as? String ?? "", pass: body["p"] as? String ?? "")
    case "ad":
      showInterstitial()
    case "idToken":
      // Yapay zekâ sunucusu için Firebase giriş anahtarı (ID token)
      let cb = Self.jsString(body["i"] as? String ?? "")
      guard let u = Auth.auth().currentUser else { js("window.__ydTok&&window.__ydTok(\(cb),'')"); return }
      u.getIDToken { [weak self] tok, _ in
        self?.js("window.__ydTok&&window.__ydTok(\(cb),\(Self.jsString(tok ?? "")))")
      }
    case "shareImage":
      let data = Data(base64Encoded: body["b"] as? String ?? "", options: .ignoreUnknownCharacters)
      var items: [Any] = []
      if let d = data, let img = UIImage(data: d) { items.append(img) }
      if let t = body["t"] as? String, !t.isEmpty { items.append(t) }
      share(items)
    case "shareText":
      share([body["t"] as? String ?? ""])
    case "shareFile":
      guard let d = Data(base64Encoded: body["b"] as? String ?? "", options: .ignoreUnknownCharacters) else { return }
      let raw = (body["n"] as? String) ?? "yukle-detayla.pdf"
      let name = raw.isEmpty ? "yukle-detayla.pdf" : raw.replacingOccurrences(of: "/", with: "-")
      let url = FileManager.default.temporaryDirectory.appendingPathComponent(name)
      do { try d.write(to: url, options: .atomic) } catch { return }
      var items: [Any] = [url]
      if let t = body["t"] as? String, !t.isEmpty { items.append(t) }
      share(items)
    case "setReminders":
      let j = body["j"] as? String ?? ""
      whenTrackingSettled { [weak self] in self?.scheduleReminders(j) }
    case "notifCheck":
      sendNotifStatus()
    case "notifRequest":
      whenTrackingSettled { [weak self] in
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { [weak self] _, _ in
          self?.sendNotifStatus()
        }
      }
    case "notifSettings":
      var s = UIApplication.openSettingsURLString
      if #available(iOS 16.0, *) { s = UIApplication.openNotificationSettingsURLString }
      if let u = URL(string: s) { DispatchQueue.main.async { UIApplication.shared.open(u) } }
    default: break
    }
  }

  // ---------------- çalışma planı hatırlatıcıları ----------------
  // JSON: {"on":true,"title":"...","items":[{"h":20,"m":0,"days":[1,2,3,4,5]}],"msgs":["..."]}  (days: 0 = Pazar)
  private func scheduleReminders(_ json: String) {
    let center = UNUserNotificationCenter.current()
    center.getPendingNotificationRequests { [weak self] reqs in
      center.removePendingNotificationRequests(withIdentifiers: reqs.map { $0.identifier }.filter { $0.hasPrefix("yd-rem-") })
      guard let data = json.data(using: .utf8),
            let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
            (o["on"] as? Bool) == true,
            let items = o["items"] as? [[String: Any]], !items.isEmpty else { return }
      let title = (o["title"] as? String) ?? "Yükle Detayla"
      let msgs = ((o["msgs"] as? [String]) ?? []).filter { !$0.isEmpty }
      center.requestAuthorization(options: [.alert, .sound, .badge]) { granted, _ in
        self?.sendNotifStatus()
        guard granted else { return }
        var n = 0
        for (k, it) in items.enumerated() {
          let h = (it["h"] as? Int) ?? 20, m = (it["m"] as? Int) ?? 0
          for day in (it["days"] as? [Int]) ?? [] where n < 60 && day >= 0 && day <= 6 {
            let content = UNMutableNotificationContent()
            content.title = title
            content.body = msgs.isEmpty ? "📚 Ders çalışma zamanı!" : msgs[n % msgs.count]
            content.sound = .default
            content.userInfo = ["open": "study"]
            var comps = DateComponents()
            comps.weekday = day + 1   // 1 = Pazar
            comps.hour = h; comps.minute = m
            let trig = UNCalendarNotificationTrigger(dateMatching: comps, repeats: true)
            center.add(UNNotificationRequest(identifier: "yd-rem-\(k)-\(day)", content: content, trigger: trig))
            n += 1
          }
        }
      }
    }
  }

  private func sendNotifStatus() {
    UNUserNotificationCenter.current().getNotificationSettings { [weak self] st in
      let s: String
      switch st.authorizationStatus {
      case .authorized, .provisional, .ephemeral: s = "granted"
      case .denied: s = "denied"
      default: s = "default"
      }
      self?.js("window.onNativeNotif && window.onNativeNotif('\(s)')")
    }
  }

  private func openFromNotification(_ what: String) {
    guard !what.isEmpty else { return }
    if pageLoaded { js("window.onNativeOpen && window.onNativeOpen(\(Self.jsString(what)))") }
    else { pendingOpen = what }
  }

  private func share(_ items: [Any]) {
    guard !items.isEmpty else { return }
    let vc = UIActivityViewController(activityItems: items, applicationActivities: nil)
    vc.popoverPresentationController?.sourceView = view
    vc.popoverPresentationController?.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.midY, width: 1, height: 1)
    present(vc, animated: true)
  }

  // ---------------- kullanıcı ----------------
  private var firebaseReady: Bool { FirebaseApp.app() != nil }

  private func userJSON(_ forced: User? = nil, provider: String? = nil) -> String {
    guard firebaseReady, let u = forced ?? Auth.auth().currentUser else { return "" }
    var prov = provider ?? ""
    var name = u.displayName ?? ""
    var email = u.email ?? ""
    for info in u.providerData {
      if provider == nil {
        if info.providerID == "password", prov.isEmpty { prov = "E-posta" }
        if info.providerID == "google.com" { prov = "Google" }
        if info.providerID == "apple.com" { prov = "Apple" }
      }
      if name.isEmpty, let n = info.displayName { name = n }
      if email.isEmpty, let e = info.email { email = e }
    }
    if name.isEmpty { name = email.components(separatedBy: "@").first ?? "Kullanıcı" }
    if name.isEmpty { name = "Kullanıcı" }
    let o: [String: Any] = ["uid": u.uid, "name": name, "email": email,
                            "photo": u.photoURL?.absoluteString ?? "", "provider": prov]
    guard let d = try? JSONSerialization.data(withJSONObject: o), let s = String(data: d, encoding: .utf8) else { return "" }
    return s
  }

  private func sendUser(_ u: User?, provider: String) {
    let s = userJSON(u, provider: provider)
    let q = Self.jsString(s)
    js("window.__YD_USER=\(q); window.onNativeAuth && window.onNativeAuth(\(q));")
  }

  private func sendError(_ msg: String) {
    let o = ["error": msg]
    let s = (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
    js("window.onNativeAuth && window.onNativeAuth(\(Self.jsString(s)));")
  }

  private func sendDeleted(ok: Bool, error: String = "") {
    let o: [String: Any] = ok ? ["ok": true] : ["ok": false, "error": error]
    let s = (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
    if ok { js("window.__YD_USER='';") }
    js("window.onNativeDeleted && window.onNativeDeleted(\(Self.jsString(s)));")
  }

  // ---------------- e-posta ve şifre ----------------
  private func emailAuth(kind: String, email: String, pass: String) {
    guard firebaseReady else { sendError("Giriş sistemi henüz ayarlanmadı (Firebase)."); return }
    if kind == "forgot" {
      Auth.auth().sendPasswordReset(withEmail: email) { [weak self] error in
        guard let self = self else { return }
        if let error = error { self.sendReset(ok: false, error: Self.emailErr(error)) } else { self.sendReset(ok: true) }
      }
      return
    }
    let done: (AuthDataResult?, Error?) -> Void = { [weak self] result, error in
      guard let self = self else { return }
      if let error = error { self.sendError(Self.emailErr(error)); return }
      self.sendUser(result?.user, provider: "E-posta")
    }
    if kind == "up" { Auth.auth().createUser(withEmail: email, password: pass, completion: done) }
    else { Auth.auth().signIn(withEmail: email, password: pass, completion: done) }
  }
  private func sendReset(ok: Bool, error: String = "") {
    let o: [String: Any] = ok ? ["ok": true] : ["ok": false, "error": error]
    let s = (try? JSONSerialization.data(withJSONObject: o)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
    js("window.onNativeReset && window.onNativeReset(\(Self.jsString(s)));")
  }
  static func emailErr(_ error: Error) -> String {
    let code = (error as NSError).code
    switch code {
    case 17008: return "Geçerli bir e-posta yaz."
    case 17026: return "Şifre en az 6 karakter olmalı."
    case 17007, 17025: return "Bu e-posta ile zaten üyelik var. Giriş yap."
    case 17004, 17009, 17011: return "E-posta ya da şifre hatalı."
    case 17006: return "E-posta ile giriş şu an kapalı."
    case 17010: return "Çok fazla deneme. Biraz sonra tekrar dene."
    case 17020: return "İnternet bağlantını kontrol et."
    default: return "İşlem yapılamadı. Tekrar dene. (\(code))"
    }
  }

  // ---------------- Google ----------------
  private func startGoogle() {
    guard firebaseReady, let clientID = FirebaseApp.app()?.options.clientID else {
      finishAuth(error: "Giriş sistemi henüz ayarlanmadı (Firebase)."); return
    }
    GIDSignIn.sharedInstance.configuration = GIDConfiguration(clientID: clientID)
    GIDSignIn.sharedInstance.signIn(withPresenting: self) { [weak self] result, error in
      guard let self = self else { return }
      if let error = error {
        let cancelled = (error as NSError).code == -5   // kGIDSignInErrorCodeCanceled
        self.finishAuth(error: cancelled ? "Giriş iptal edildi." : "Google girişi yapılamadı: \(error.localizedDescription)")
        return
      }
      guard let user = result?.user, let idToken = user.idToken?.tokenString else {
        self.finishAuth(error: "Google girişi okunamadı."); return
      }
      let cred = GoogleAuthProvider.credential(withIDToken: idToken, accessToken: user.accessToken.tokenString)
      self.useCredential(cred, provider: "Google", appleAuthCode: nil)
    }
  }

  // ---------------- Apple ----------------
  private func startApple() {
    guard firebaseReady else { finishAuth(error: "Giriş sistemi henüz ayarlanmadı (Firebase)."); return }
    appleRetried = false
    performApple()
  }
  private func performApple() {
    let nonce = Self.randomNonce()
    currentNonce = nonce
    let req = ASAuthorizationAppleIDProvider().createRequest()
    req.requestedScopes = [.fullName, .email]
    req.nonce = Self.sha256(nonce)
    let c = ASAuthorizationController(authorizationRequests: [req])
    c.delegate = self
    c.presentationContextProvider = self
    appleController = c
    appleStartedAt = Date()
    c.performRequests()
  }

  // giriş veya silme için yeniden doğrulama
  private func useCredential(_ cred: AuthCredential, provider: String, appleAuthCode: String?) {
    if pending == .deleteAccount, let user = Auth.auth().currentUser {
      user.reauthenticate(with: cred) { [weak self] _, error in
        guard let self = self else { return }
        if let error = error { self.pending = .none; self.sendDeleted(ok: false, error: error.localizedDescription); return }
        self.revokeThenDelete(appleAuthCode: appleAuthCode)
      }
      return
    }
    Auth.auth().signIn(with: cred) { [weak self] result, error in
      guard let self = self else { return }
      self.pending = .none
      if let error = error { self.sendError("\(provider) girişi başarısız: \(error.localizedDescription)"); return }
      self.sendUser(result?.user, provider: provider)
    }
  }

  private func finishAuth(error: String) {
    if pending == .deleteAccount { pending = .none; sendDeleted(ok: false, error: error) }
    else { pending = .none; sendError(error) }
  }

  // ---------------- hesap silme ----------------
  private func deleteAccount() {
    guard firebaseReady, let user = Auth.auth().currentUser else { sendDeleted(ok: true); return }
    pending = .deleteAccount
    // Apple ile girenlerde Apple'daki izin de geri alınır: önce Apple'dan yeni bir yetki kodu alınır
    if user.providerData.contains(where: { $0.providerID == "apple.com" }) { startApple(); return }
    user.delete { [weak self] error in
      guard let self = self else { return }
      if let e = error as NSError?, e.code == 17014 {   // requiresRecentLogin
        if !user.providerData.contains(where: { $0.providerID == "google.com" }) {   // e-posta üyeliği
          self.pending = .none
          self.sendDeleted(ok: false, error: "Güvenlik için çıkış yapıp yeniden giriş yap, sonra hesabını tekrar sil.")
          return
        }
        self.startGoogle()   // yeniden doğrula, sonra sil
        return
      }
      self.pending = .none
      if let error = error { self.sendDeleted(ok: false, error: error.localizedDescription); return }
      GIDSignIn.sharedInstance.signOut()
      self.sendDeleted(ok: true)
    }
  }

  private func revokeThenDelete(appleAuthCode: String?) {
    let del = { [weak self] in
      guard let self = self, let user = Auth.auth().currentUser else { self?.pending = .none; self?.sendDeleted(ok: true); return }
      user.delete { [weak self] error in
        guard let self = self else { return }
        self.pending = .none
        if let error = error { self.sendDeleted(ok: false, error: error.localizedDescription); return }
        GIDSignIn.sharedInstance.signOut()
        self.sendDeleted(ok: true)
      }
    }
    if let code = appleAuthCode {
      Auth.auth().revokeToken(withAuthorizationCode: code) { _ in del() }
    } else { del() }
  }

  // ---------------- nonce ----------------
  static func randomNonce(length: Int = 32) -> String {
    let chars = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVXYZabcdefghijklmnopqrstuvwxyz-._")
    var result = ""
    var remaining = length
    while remaining > 0 {
      var bytes = [UInt8](repeating: 0, count: 16)
      _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
      for b in bytes where remaining > 0 && Int(b) < chars.count * (256 / chars.count) {
        result.append(chars[Int(b) % chars.count]); remaining -= 1
      }
    }
    return result
  }
  static func sha256(_ input: String) -> String {
    SHA256.hash(data: Data(input.utf8)).map { String(format: "%02x", $0) }.joined()
  }

  // ---------------- izleme izni + reklamlar ----------------
  private var activeObs: NSObjectProtocol?
  override func viewDidAppear(_ animated: Bool) {
    super.viewDidAppear(animated)
    if activeObs == nil {
      activeObs = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
        self?.requestTrackingIfNeeded()
      }
    }
    requestTrackingIfNeeded()
  }
  private var trackingAsking = false
  private var trackingTries = 0
  private var afterTrackingQueue: [() -> Void] = []
  // İzleme izni (ATT) açılışta, giriş ekranından ÖNCE ve başka hiçbir pencere açık değilken sorulur.
  // App Review 2.1 (iOS 27): pencere başka bir izin penceresiyle aynı anda istenirse ya da uygulama tam
  // etkin değilken istenirse iOS onu sessizce atlar (.notDetermined döner). Bu yüzden:
  //  - etkin olmayı ve açık pencere kalmamasını bekleriz,
  //  - sonuç hâlâ .notDetermined ise birkaç kez yeniden deneriz,
  //  - bildirim izni gibi diğer izinler ATT bitene kadar bekletilir (whenTrackingSettled).
  private func requestTrackingIfNeeded() {
    guard !trackingAsking else { return }
    guard ATTrackingManager.trackingAuthorizationStatus == .notDetermined else { afterTracking(); return }
    trackingAsking = true
    DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
      guard let self = self else { return }
      guard UIApplication.shared.applicationState == .active, self.presentedViewController == nil,
            self.view.window != nil else {
        self.trackingAsking = false; self.retryTracking(); return
      }
      ATTrackingManager.requestTrackingAuthorization { [weak self] status in
        DispatchQueue.main.async {
          guard let self = self else { return }
          self.trackingAsking = false
          if status == .notDetermined { self.retryTracking() } else { self.afterTracking() }
        }
      }
    }
  }
  private func retryTracking() {
    guard trackingTries < 10 else { flushAfterTracking(); return }
    trackingTries += 1
    DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) { [weak self] in self?.requestTrackingIfNeeded() }
  }
  /// Bildirim izni gibi başka bir sistem penceresi açmadan önce çağrılır: ATT cevaplanana kadar bekletir.
  private func whenTrackingSettled(_ f: @escaping () -> Void) {
    DispatchQueue.main.async { [weak self] in
      guard let self = self else { return }
      if ATTrackingManager.trackingAuthorizationStatus != .notDetermined || self.trackingTries >= 10 { f() }
      else { self.afterTrackingQueue.append(f); self.requestTrackingIfNeeded() }
    }
  }
  private func flushAfterTracking() {
    let q = afterTrackingQueue; afterTrackingQueue.removeAll(); q.forEach { $0() }
  }
  private func afterTracking() {
    flushAfterTracking()
    if Self.adsReady && !askedConsent { askedConsent = true; setupAds() }
  }
  private func setupAds() {
    let info = ConsentInformation.shared
    info.requestConsentInfoUpdate(with: RequestParameters()) { [weak self] _ in
      guard let self = self else { return }
      ConsentForm.loadAndPresentIfRequired(from: self) { [weak self] _ in self?.startAdsIfAllowed() }
    }
    if info.canRequestAds { startAdsIfAllowed() }
  }
  private func startAdsIfAllowed() {
    guard ConsentInformation.shared.canRequestAds, !adsStarted else { return }
    adsStarted = true
    MobileAds.shared.start(completionHandler: nil)
    loadInter()
    loadBant()
  }
  private func loadBant() {
    guard adsStarted, bant == nil else { return }
    let unit = (Bundle.main.object(forInfoDictionaryKey: "YDAdBanner") as? String) ?? ""
    guard unit.hasPrefix("ca-app-pub-") else { return }
    let gen = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
    let b = BannerView(adSize: currentOrientationAnchoredAdaptiveBanner(width: gen))
    b.adUnitID = unit
    b.rootViewController = self
    b.delegate = self
    b.translatesAutoresizingMaskIntoConstraints = false
    bantKutu.addSubview(b)
    NSLayoutConstraint.activate([
      b.centerXAnchor.constraint(equalTo: bantKutu.centerXAnchor),
      b.topAnchor.constraint(equalTo: bantKutu.topAnchor),
    ])
    bant = b
    b.load(Request())
  }
  private func loadInter() {
    guard adsStarted, inter == nil, !interLoading else { return }
    interLoading = true
    let unit = (Bundle.main.object(forInfoDictionaryKey: "YDAdInterstitial") as? String) ?? ""
    InterstitialAd.load(with: unit, request: Request()) { [weak self] ad, _ in
      self?.interLoading = false; self?.inter = ad
    }
  }
  private func showInterstitial() {
    guard let ad = inter, presentedViewController == nil else { loadInter(); js("window.reklamBitti&&reklamBitti(0)"); return }
    inter = nil
    ad.fullScreenContentDelegate = self
    ad.present(from: self)
  }
}

extension AppViewController: FullScreenContentDelegate {
  func adDidDismissFullScreenContent(_ ad: FullScreenPresentingAd) { loadInter(); js("window.reklamBitti&&reklamBitti(1)") }
  func ad(_ ad: FullScreenPresentingAd, didFailToPresentFullScreenContentWithError error: Error) { loadInter(); js("window.reklamBitti&&reklamBitti(0)") }
}

extension AppViewController: BannerViewDelegate {
  func bannerViewDidReceiveAd(_ b: BannerView) {
    bantYukseklik.constant = b.adSize.size.height
    view.layoutIfNeeded()
  }
  func bannerView(_ b: BannerView, didFailToReceiveAdWithError error: Error) {
    // yüklenemezse 60 sn sonra yeniden dene (bu arada yer kaplamaz)
    DispatchQueue.main.asyncAfter(deadline: .now() + 60) { [weak b] in b?.load(Request()) }
  }
}

extension AppViewController: ASAuthorizationControllerDelegate, ASAuthorizationControllerPresentationContextProviding {
  func presentationAnchor(for controller: ASAuthorizationController) -> ASPresentationAnchor {
    if let w = view.window { return w }
    let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }
    return windows.first(where: { $0.isKeyWindow }) ?? windows.first ?? ASPresentationAnchor()
  }
  func authorizationController(controller: ASAuthorizationController, didCompleteWithAuthorization authorization: ASAuthorization) {
    appleController = nil
    guard let cred = authorization.credential as? ASAuthorizationAppleIDCredential,
          let nonce = currentNonce,
          let tokenData = cred.identityToken, let idToken = String(data: tokenData, encoding: .utf8) else {
      finishAuth(error: "Apple girişi okunamadı."); return
    }
    let code = cred.authorizationCode.flatMap { String(data: $0, encoding: .utf8) }
    let fc = OAuthProvider.appleCredential(withIDToken: idToken, rawNonce: nonce, fullName: cred.fullName)
    useCredential(fc, provider: "Apple", appleAuthCode: code)
  }
  func authorizationController(controller: ASAuthorizationController, didCompleteWithError error: Error) {
    appleController = nil
    let ns = error as NSError
    let cancelled = ns.domain == ASAuthorizationErrorDomain && ns.code == ASAuthorizationError.Code.canceled.rawValue
    // Giriş penceresi açılmadan (1 sn içinde) "iptal" dönerse kullanıcı iptal etmemiştir: bir kez yeniden dene
    if cancelled && !appleRetried && Date().timeIntervalSince(appleStartedAt) < 1.0 {
      appleRetried = true
      DispatchQueue.main.asyncAfter(deadline: .now() + 0.7) { [weak self] in self?.performApple() }
      return
    }
    if cancelled && Date().timeIntervalSince(appleStartedAt) < 1.0 {
      finishAuth(error: "Apple ile giriş penceresi açılamadı. Ayarlar'da Apple Hesabına giriş yapıldığını kontrol edip tekrar dene.")
      return
    }
    finishAuth(error: cancelled ? "Giriş iptal edildi." : "Apple girişi yapılamadı (\(ns.code)): \(error.localizedDescription)")
  }
}

// Bildirimler: uygulama açıkken de göster, dokununca çalışma ekranını aç
extension AppViewController: UNUserNotificationCenterDelegate {
  func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                              withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
    if #available(iOS 14.0, *) { completionHandler([.banner, .list, .sound]) } else { completionHandler([.alert, .sound]) }
  }
  func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                              withCompletionHandler completionHandler: @escaping () -> Void) {
    let what = (response.notification.request.content.userInfo["open"] as? String) ?? ""
    DispatchQueue.main.async { [weak self] in self?.openFromNotification(what); completionHandler() }
  }
}

// WKUserContentController denetleyiciyi güçlü tutar; döngüyü kırmak için zayıf aracı
private final class WeakMessageHandler: NSObject, WKScriptMessageHandler {
  weak var target: AppViewController?
  init(_ t: AppViewController) { target = t }
  func userContentController(_ c: WKUserContentController, didReceive message: WKScriptMessage) {
    if let body = message.body as? [String: Any] { target?.handle(body) }
  }
}

// dış bağlantılar Safari'de açılır
extension AppViewController: WKNavigationDelegate, WKUIDelegate {
  func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
               decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
    guard let url = action.request.url else { decisionHandler(.allow); return }
    if url.scheme == Self.scheme || url.scheme == "about" || url.scheme == "data" || url.scheme == "blob" {
      decisionHandler(.allow); return
    }
    if action.targetFrame?.isMainFrame == false && (url.scheme == "https" || url.scheme == "http") && action.navigationType == .other {
      decisionHandler(.allow); return
    }
    UIApplication.shared.open(url)
    decisionHandler(.cancel)
  }
  func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { webView.reload() }
  func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
    pageLoaded = true
    if !pendingOpen.isEmpty {
      let o = pendingOpen; pendingOpen = ""
      // web tarafı açılışta verileri yükler; onNativeOpen hazır olmayı kendisi bekler
      js("window.onNativeOpen && window.onNativeOpen(\(Self.jsString(o)))")
    }
  }
}

// Uygulama içindeki public/ klasörünü "yukle://app/..." adresinden sunar
private final class BundleSchemeHandler: NSObject, WKURLSchemeHandler {
  let root: URL
  init(root: URL) { self.root = root.standardizedFileURL }

  func webView(_ webView: WKWebView, start task: WKURLSchemeTask) {
    guard let url = task.request.url else { task.didFailWithError(URLError(.badURL)); return }
    var path = url.path
    if path.isEmpty || path == "/" { path = "/index.html" }
    let file = root.appendingPathComponent(String(path.dropFirst())).standardizedFileURL
    guard file.path.hasPrefix(root.path), let data = try? Data(contentsOf: file) else {
      let r = HTTPURLResponse(url: url, statusCode: 404, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "text/plain"])!
      task.didReceive(r); task.didReceive(Data()); task.didFinish(); return
    }
    let headers = ["Content-Type": Self.mime(file.pathExtension), "Content-Length": String(data.count), "Cache-Control": "no-cache"]
    let r = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: headers)!
    task.didReceive(r); task.didReceive(data); task.didFinish()
  }
  func webView(_ webView: WKWebView, stop task: WKURLSchemeTask) {}

  static func mime(_ ext: String) -> String {
    switch ext.lowercased() {
    case "html", "htm": return "text/html; charset=utf-8"
    case "js": return "text/javascript; charset=utf-8"
    case "css": return "text/css; charset=utf-8"
    case "json": return "application/json"
    case "png": return "image/png"
    case "svg": return "image/svg+xml"
    default: return "application/octet-stream"
    }
  }
}
