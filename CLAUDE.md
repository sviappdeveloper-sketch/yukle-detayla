# Yükle Detayla — Claude devir notu

Bu dosya, uygulamada hangi Claude hesabı veya oturumu çalışırsa çalışsın kaldığı yerden devam edebilmesi için tutulur.
GitHub: `sviappdeveloper-sketch/yukle-detayla` (herkese açık depo; APK'lar ücretsiz derlensin diye)

## Çalışma kuralları (her oturumda uy)
- Kullanıcı kodlama bilmiyor ve Türkçe yazıyor. Türkçe ve sade cevap ver.
- Kullanıcı açıkça istemedikçe son kayıtlı sürümdeki hiçbir özelliği silme veya kaybetme. Değiştirmeden önce mevcut olanı diğer dallar dahil kontrol et.
- Uygulamaları birbirine karıştırma. Bir uygulamanın Firebase, giriş veya mağaza ayarı değişirken diğerlerinin ayarına dokunma.
- Geliştirici adını her yerde tam olarak **Svi App Developer** diye yaz. Site sviapp.com, iletişim adresi iletisim@sviapp.com.
- Derlemeyi teslim ederken yalnızca APK dosyasının kendisini gönder. Zip, rar veya yanında başka dosya olmasın.
- Tüm testlerde (TestFlight ve Play) sitaresivi@icloud.com test kullanıcısı olarak ekli olsun.
- Mağaza ve konsol adımlarını (AdMob, Play Console, App Store Connect, Firebase) mümkün olduğunca kendin yap.
- Derlemeler ücretsiz yoldan, GitHub Actions ile yapılıyor. Codemagic dakikaları bitti.
- **Bu dosyayı güncel tut:** Her oturumun sonunda yaptığın işi tarihiyle "Son işlemler" bölümünün en üstüne ekle, "Bekleyen işler" bölümünü güncelle, sonra commit'leyip push'la.

## Uygulama durumu
- **Otomatik testler (2026-12-07):** `tool/test_uygulama.py` (Playwright): girişsiz giriş ekranı; sahte üyeyle (köprü taklidi) ana menü ve menüdeki bölümler; JS hatası olursa kalır. `android-apk.yml` derlemeden önce çalıştırır. Yeni ekran eklenince teste ekle.
- **Firebase Crashlytics (2026-12-07):** Android: Crashlytics Gradle eklentisi 3.0.2 (google-services.json zaten vardı) + `firebase-crashlytics` (bom 33.7.0), release'de `mappingFileUploadEnabled false`. iOS: SPM FirebaseCrashlytics (Firebase paketi zaten vardı), dSYM betiği, PrivacyInfo'ya CrashData. JS hataları index.html başındaki betikle `Android.logErr` → Android `recordException`, iOS köprüsünde `logErr` → `Crashlytics.record`. **ASC Uygulama Gizliliği'ne 'Crash Data' ve Play Veri güvenliği'ne 'Kilitlenme günlükleri' eklenmeli** (yapılmadıysa). Play'e yükleme: hafiz-kardesim deposundaki ortak `play-yukle.yml` (uygulama=yukle-detayla), tek tık.
- Kullanıcı PDF yüklüyor, uygulama yapay zekâ ile özet ve test üretiyor. Sürüm **1.3**.
- Web arayüzü tek dosya: `app/src/main/assets/index.html` (iOS derlemesinde `ios/public` olarak kopyalanır). Android köprüsü `window.Android` (MainActivity.Bridge), iOS aynı adla `AppViewController.bridgeJS` içinde.
- Hatırlatıcılar: Android `Reminders.java` + `ReminderReceiver` + `BootReceiver` (AlarmManager, POST_NOTIFICATIONS izni); iOS `UNUserNotificationCenter` (yd-rem-* kimlikleri). Ayarlar web tarafında `META.plan`, günlük sayaç `META.stats`.
- Geri tuşu: web `window.appBack` her zaman true döner; ana menü/girişte çıkış onayı sorar, "Evet" → `Android.exitApp()`. Android 13+ için OnBackInvokedCallback (manifestte enableOnBackInvokedCallback=true).
- Android tarafı Gradle ile, iOS tarafı `ios/` klasöründe. Yapay zekâ sunucusu `worker/` klasöründe. Sunucu yalnızca giriş yapmış üyelere, kişi başı günlük sınırla hizmet veriyor.
- Gerçek AdMob reklam kimlikleri kullanılıyor (test reklamı değil).
- GitHub Actions iş akışları: `android-apk.yml` (APK ve AAB), `appstore.yml`, `appstore-gonder.yml`, `testflight.yml`.
- Dallar: main, aab, apk-build, play-api-36.

## Son işlemler (en yeni en üstte)
- 2026-12-07: Gemini işçi düzeni kuruldu: `AGENTS.md`, `GEMINI.md`, `docs/ARCHITECTURE.md` eklendi. Claude mimar; işler `gemini-task` etiketli issue olarak (İngilizce) açılır, Gemini/Jules `gemini/` ile başlayan dalda PR açar, Claude inceler, kullanıcı birleştirir. Mimari değişince `docs/ARCHITECTURE.md` de güncellenir.
- 2026-12-07 18:30: Kullanıcı onayıyla **Play Veri güvenliği formu baştan dolduruldu** ve incelemeye gönderildi (yalnız bu değişiklik). Hesap: kullanıcı adı+şifre ve OAuth, silme URL'si https://sviappdeveloper-sketch.github.io/yukle-detayla/hesap-silme.html. Toplanan (paylaşılmayan): Ad, E-posta, Kullanıcı kimlikleri (zorunlu; işlevsellik + hesap yönetimi), Dosyalar ve dokümanlar (PDF; kısa süreli işlenir, işlevsellik). AdMob nedeniyle toplanan + paylaşılan (Turnuva formuyla aynı): Yaklaşık konum, Uygulama işlemleri, Cihaz veya diğer kimlikler (analiz, reklam, sahtekarlık önleme); Kilitlenme günlükleri ve Teşhisler (analiz).
- 2026-12-07 14:50: App Store Uygulama Gizliliği'ne 'Crash Data' eklendi ve yayımlandı. ~~Play Veri güvenliği formu 'veri toplanmıyor' diyordu~~ (18:30'da düzeltildi) (oysa AdMob, hesap/e-posta ve PDF yükleme var); sonraki Play yüklemesinden önce form baştan doğru doldurulmalı (kullanıcıya soruldu).
- 2026-12-07: Kullanıcı (Bulmaca Sayfası oturumundan) tüm uygulamalara test + otomatik yükleme + çökme raporu istedi. Otomatik testler ve Crashlytics (Android + iOS) eklendi. Derleme yalnız elle (Run workflow) başladığı için derlenmedi; mağazalara gönderilmedi.
- 2026-12-02 (01:52): Kullanıcı reklam değişikliğini (alt bant + yalnız belirli anlarda tam ekran) **iptal etti**; iki commit (73e7519, c13a1c6) geri alındı (git revert). Uygulama eski düzende: tam ekran reklam yalnız belge oluşturmada, banner yok. İleride istenirse revert commit'leri geri alınarak getirilebilir. AdMob'da oluşturulan "Alt bant" banner birimleri (Android /4824118006, iOS /9944135634) kullanıcı isteğiyle AdMob\'dan **kaldırıldı** (01:55).
- 2026-12-01 (gece): **Apple reddi nedeni (2.1):** incelemeci iOS 27.2.1'de ATT (izleme izni) penceresini göremedi. Apple'ın incelediği derleme 19 Kasım'ınkiydi (ATT 26 Kasım'da eklendi); 26 Kasım'daki cevap videosunda da ATT görünmüyordu. Düzeltme (commit 29d22ad): ATT ancak uygulama etkinken, pencere görünürken ve başka ekran açık değilken istenir; sonuç .notDetermined dönerse 2 sn arayla 10 kez yeniden denenir; bildirim izni istekleri (`setReminders`, `notifRequest`) ATT cevaplanana kadar bekletilir (`whenTrackingSettled`). İnceleme notuna ATT açıklaması eklendi. `appstore.yml` ile derleme 202611302230 yüklendi ve sürüme bağlandı; betiğin yeni gönderim açması 409 verdi (sürüm eski 'Unresolved Issues' gönderiminde). App Store Connect'te (Claude tarayıcısı, kullanıcı oturumu) sürüm sayfasında 'Update Review' → gönderim sayfasında 'Resubmit to App Review' ile **1.3.0 incelemeye gönderildi (Waiting for Review)**. Betiğin açtığı boş taslak gönderim (0 öğe) duruyor, zararsız. Not: `tool/asc_islem.py` reddedilmiş (UNRESOLVED_ISSUES) gönderim varken yenisini açmak yerine o gönderimi yeniden göndermeli; ileride düzelt.
- 2026-12-01: Kullanıcı isteğiyle mağazalara gönderildi. Play: 1.3 AAB (sürüm kodu 1019) kapalı test (alpha) kanalına yüklendi (hafiz-kardesim `play-yukle.yml`, uygulama=yukle-detayla). iOS: `appstore.yml` gonder=true ile 1.3.0 derlendi ve App Store Connect'e yüklendi; sürüm 1.3.0 açıldı. Ama Apple derlemeyi ~50 dk içinde işleyip göstermedi, bu yüzden incelemeye **gönderilemedi** (`appstore-gonder.yml` de 'bağlı derleme yok' dedi). Derleme görününce `appstore-gonder.yml` (gonder=true) yeniden çalıştırılmalı; Apple 'Invalid Binary' e-postası attıysa ona bak.
- 2026-11-29: 1.3 APK derlendi (Actions #9, başarılı) ve kullanıcıya gönderildi. Claude masaüstü uygulamasının tarayıcısında GitHub hesabı açık; derleme oradan "Run workflow" ile başlatılabilir (GitHub bağlayıcısı oturum istiyor).
- 2026-11-29: Sürüm 1.3: (1) Şifremi unuttum ayrı pencere oldu, giriş ekranında her zaman görünür; e-posta üyeleri profilden şifre değiştirebilir. (2) Geri tuşu bir önceki ekrana, sonunda ana menüye döner; ana menüde ve girişte "Uygulamadan çıkmak istiyor musun?" sorulur. (3) Çalışma Planı ekranı: çalışma günleri, günlük soru hedefi, seri (🔥), son 7 gün, karışık sorularla çalışmaya başla. (4) Bildirim hatırlatıcısı: seçilen gün ve saatlerde (en fazla 5 saat) bildirim; dokununca Çalışma Planı açılır. (5) Yazılı test (boşluk doldurma): yüklemede, belge sayfasında ve konulara göre test ekranında üretilir; ipucu, cevabı gör, PDF paylaşımı. Cevap kontrolü esnek: büyük/küçük harf, Türkçe harfler, ekler, küçük yazım hataları, rakam/yazı ve "kabul" listesi doğru sayılır; sayılar tam eşleşmeli. Yanlışta "yapay zekâ değerlendirsin" düğmesi var.
- 2026-11-26: İletişim e-postası iletisim@sviapp.com oldu.
- 2026-11-26: TestFlight'a sitaresivi@icloud.com test kullanıcısı olarak eklendi; gerekirse dış test grubu kuruluyor.
- 2026-11-26: Giriş ekranında "E-posta ile giriş" düğmesi, Google ve Apple düğmeleri kadar belirgin yapıldı.
- 2026-11-26: Gerçek AdMob kimlikleri (iOS ve Android) eklendi. iOS'ta izleme izni (ATT) penceresi gösteriliyor (App Review 2.1).
- 2026-11-24: APK derlemesi Play Store paketini (AAB) de üretiyor.
- 2026-11-23: Güvenlik: yapay zekâya yalnızca üyeler erişebiliyor ve günlük sınır var.
- 2026-11-19: 1.2 sürümü: PDF'de iki parmakla yakınlaştırma, PDF silme, Belgelerim, kısa/uzun/yeni özet, kısa/uzun/yeni test ve konulara göre test. App Store derlemesi GitHub Actions'a taşındı.

## Bekleyen işler / kontrol edilecekler
- 21 Ara 2026: Kullanıcı isteği: destek/iletişim e-postası sviapp.developer@gmail.com yerine iletisim@sviapp.com. Değişiklik `claude/iletisim-eposta` dalında (main'e push derleme/mağaza akışlarını tetiklediği için ayrı dal). **Bir sonraki güncellemede bu dalı main'e al.** Yönetici kimliği olarak kullanılan e-posta listelerine dokunulmadı.
- App Store 1.3.0 incelemede (1 Aralık gece). Apple yine ATT videosu isterse: kullanıcı TestFlight'tan temiz kurulumla açılıştaki izin penceresini ekran kaydına alıp göndersin, App Store Connect'te gönderimin mesajına cevap olarak eklenir.
- 1.3 APK'sını (Actions #9) telefonda dene: bildirim izni, hatırlatmanın geldiği saat, bildirime dokununca açılış, geri tuşu ve çıkış onayı. Sonra Play Console'a AAB, App Store'a 1.3 gönder.
- 1.2'nin App Store'daki inceleme ve yayın durumunu App Store Connect'ten kontrol et.
