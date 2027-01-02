# Texniki borc və prioritetlər

`docs/PLAN.md`-nin açıq bəndlərinin prioritetə görə düzülmüş görünüşüdür: hər bəndin tam təsviri PLAN-dadır, burada
yalnız nə olduğu, nəyi gözlədiyi və sırası yazılır. Yeni işə başlamazdan əvvəl bu siyahıya baxılır; bənd bağlananda
PLAN-da `[x]` olur və buradan silinir.

## Yüksək prioritet

**Sahibin qərarı (2026-09-30):** Faza 14-ün və köhnə Faza 8-in açıq bəndləri növbəti işlərin başındadır. Sıra
təklifdir (az asılılıqlı olan əvvəl); sahib dəyişə bilər.

| # | İş | Nə verir | Nə gözləyir |
|---|----|----------|-------------|
| 1 | **Versiyalar arası müqayisə** (regressiya baseline) | Nəticə fərqi, səhifə sürəti və görünüş fərqi hazırdır (2026-10-01: `petek compare [--visual fail]`, panelin **Müqayisə**-si, MCP `compare_runs`, `--release`, `site_health`-in `perf` və `look`-u, ADR-0014). Qalan: əlçatanlıq ölçüsü. | Əlçatanlıq ölçüsü (axe-core) yeni kitabxanadır: qayda 11, sahibin təsdiqi. Vizual fərqin standart dəyərləri sahibin baxışını gözləyir (PLAN, "Qərar gözləyən suallar"). |
| 2 | **Canlı saytın "yalnız oxu" müşahidəsi** | 2–3 ziyarətçi agent cədvəllə (cron) canlı sayta baxır, heç nə yazmır; pisləşmə olanda xəbər verir. | Yeni kitabxana yoxdur (ziyarətçi run artıq var). Canlı host `PETEK_ALLOW_PRODUCTION` ilə açıq icazə istəyir (qayda 8). |
| 3 | **API adapteri** (brauzersiz test) | Saytın API-sini brauzersiz, eyni sübut və hesabat qaydası ilə yoxlamaq. | Yeni kitabxana yoxdur (Ktor client). |
| 4 | **LLM hakim** (yalnız `LLM_JUDGED`) | Kodun qərar verə bilmədiyi yerdə (məs. mətnin mənası) AI-ın rəyi, ən zəif sübut səviyyəsi kimi. | Qayda 2 ilə sərhəd: kodun hökmünü heç vaxt dəyişmir, yalnız ayrıca işarəli rəy əlavə edir. |
| 5 | **Hazır qoşma paketləri** (Spring Boot starter, Express router, Laravel paketi) | Hədəf sayt `docs/TARGET_CONTRACT.md`-dəki test API-sini bir sətirlə qoşur. | Hər ekosistemdə yeni asılılıq (qayda 11) və sahibin dərc hesabları (Maven Central, npm, Packagist). |
| 6 | **Mobil tətbiqlər** (PLAN, "Pətək 4", Faza 26–32; ADR-0015, R17) | Android və iOS tətbiqlərini eyni agent, saat, assert və hesabatla, veblə bir ssenaridə sınamaq. Sahib planı 2026-11-27-də təsdiqləyib. | Yeni kitabxana yoxdur (`adb`, `simctl`, AXe xarici alətdir). Birinci iş Faza 26.0-dır: ASCII olmayan mətnin bir günlük sınağı (buraxılış şərti). Açıq suallar PLAN-dadır (production backend, saxta tətbiqin build-i, bir neçə maşın). |
| 7 | **Ödənişli modullar** | Bir neçə maşında sürü (Redis/NATS), hesabat tarixçəsi və ortaq panel, SSO və audit, hesabat hostingi, OpenTelemetry adapteri, Pətəkin öz poçt qutusu. | Ayrı repo (ADR-0011); açıq nüvədə yalnız portlar qalır. |

## Müddətli

- ~~**npm dərcini tokensiz yola keçirmək**~~ (2026-12-20). npmjs.com-da paketin **Trusted Publisher** bölməsində
  GitHub Actions qeyd olunub (`aslan564` / `Petek` / `npm-publish.yml`, npm publish icazəli). `npm-publish.yml` tokensiz
  (OIDC, npm 11.5.1+) dərc edir; `release.yml` öz npm addımını saxlamır, `npm-publish.yml`-i işə salıb nəticəsini gözləyir, çünki npm
  run-ı başladan workflow-un adını yoxlayır. 2026-12-28: 0.9.0-ın ilk
  tokensiz cəhdini npm rədd etdi (E404), ona görə `NPM_TOKEN` ehtiyat yol kimi `npm-publish.yml`-də qaldı. Qalan: bir tokensiz dərc uğurlu olandan sonra `NPM_TOKEN` secret-i və
  npm-dəki `petek-github` tokeni silinir.

## Adi prioritet

- **Eyni adlı iki düymə:** id-si hər açılışda dəyişən düymə adı ilə tapılır (`role=button[name="Save"]`); səhifədə belə iki
  düymə varsa, birinci görünən basılır. `MaySend.mixUp` yalnız sahələri müqayisə edir, düymələri yox.
- **Dörd dil, qalan yerlər:** rus, türk və azərbaycan saytında tək «Təsdiqlə» düyməsi adi sahələrin yanında bilərəkdən
  basılmır (`Confirmations`), ona görə belə forma yoxlanmamış qalır; ünvanda latın hərfləri ilə yazılmış rus sözlərinin
  yalnız bir hissəsi tanınır; brauzerin dili əl ilə seçilir (`PETEK_BROWSER_LOCALE`), saytın öz dilindən
  götürən `auto` yoxdur; qəsdən qoyulmuş eyni səhvlərin dörd dildə müqayisəsi yazılmayıb.
- **Bağlı səhifə çərçivədə:** `robots.txt` ilə testerlərə bağlı səhifə açıq səhifənin çərçivəsində olanda içi göstərilmir, amma
  `wait_text` və `visible_text` oradakı mətni tapa bilər, çərçivədəki linkin kliki onu bağlı səhifəyə aparanda isə klik
  geri qaytarılmır (`ClosedPathsBrowserSession` yalnız səhifənin öz ünvanına baxır).
- **Oxunmayan çərçivə və `not_visible: {text}`:** yüklənməmiş çərçivədə axtarmaq olmur, yoxlama isə bunu demədən keçir.
- **Cavab verməyən çərçivə skripti:** başqa saytın çərçivəsi (və ya səhifənin özü) sonsuz dövrə girsə, brauzerə verilən sual
  qayıtmır; Playwright-ın `evaluate`-inin vaxt həddi yoxdur.
- **Adsız `download` yoxlaması:** `name_matches` olmayan qısa yoxlama addımın bütün fayllarını gözləyir və vaxtı bitəndə
  gələn böyük faylı ləğv edir, sonrakı yoxlama onu tapmır. Bir addımda bir neçə `download` varsa, hamısına ad yazılmalıdır.
- **Çərçivəli səhifə oxunarkən dəyişəndə:** səhifə məhz `contentFrame()` anında başqa ünvana keçsə, Playwright "Element is not
  attached" deyir və oxuma təkrarlanmır, tester bir gediş itirir (`FrameReader.framesOf`).
- **İki dəfə yazılan qeyd çərçivədə:** `double_click` sətir sayını səhifədən, eyni sətirləri çərçivədən götürə bilər; siyahı həm
  səhifədə, həm saytın çərçivəsində olanda ikiqat yazı görünməyə bilər (`PlaywrightBrowserSession.rowsWith`).
- **`java.net.URI`-nin qəbul etmədiyi ünvanlar:** sorğusunda `{`, `}`, `|` olan səhifəni agent saytdan kənar sayır, `links()` isə
  xəta verir. `ProductionHosts.hostOf` kimi dözümlü oxuma lazımdır (`DefaultAgentLoop.hostOf`, `StepEvidence`).
- **Brauzerin saxladığı forma:** heç nə göndərilməyibsə, `saved_once`-dan əvvəlki yoxlamanın qeydi bunu və saxlayan sahənin
  adını deyir, amma brauzerin öz sözünü (`validationMessage`) yazmır: onu oxumaq üçün `BrowserSession`-a yeni metod lazımdır.
- **`do` mətni sahəyə sığmayanda:** layihənin nişanı ("Pətək yoxlaması … {pass}") sahənin `maxlength`-indən uzun ola bilər, brauzer
  onu kəsir və addım öz mətnini tapmır. Kəşfiyyat sahənin uzunluğunu yadda saxlamır (`FieldModel`), ona görə nişan qısaldılmır.
- **Siyahı və qeyd yoxlamalarının xırdaları:** şərh yazılan forma siyahılı səhifədə qeyd sayılır; «Check-in/Check-out» və «End date
  (optional)» dövr kimi oxunmur; ilk sahə «Yer/Место» ad kimi götürülür; «Günel», «Sabahat» kimi adlar vaxt sözü sayılıb sütun
  yoxlanmır; «Shipping cost: low to high» qiymətə görə yoxlanır; «Sent EUR 2000» tarix kimi oxunur; «Downgrade», «Void invoice»,
  «Aboneliği bitir» ləğv sayılmır; «Reply & close», «Müdirə göndər», «Ответить и решить», «Yöneticiye gönder» qeydi dəyişən düymə
  kimi tanınmır, «Fayl yüklə», «Прикрепить файл» isə tanınmadığı üçün basılmır (`MaySend`); yaratma sözləri iki siyahıdadır (`AboutOthers.MAKING`, `Resources.VERB_SEGMENTS`).
- **0.12.2 kod yoxlamasından qalan xırdalar:** valyuta siyahısı dörd yerdədir (`basket-facts.js`, `OrderSums`, `PageTotals`,
  `ValueFormats`), «səbətə at» sözləri iki yerdə (`basket-facts.js`, `ShopPages`), «seçim yoxdur» sözləri iki yerdə (`NO_CHOICE`,
  `NO_FILTER`): yeni dil əlavə olunanda hamısı yenilənməlidir; bir-birinin üstünə düşən yazıların axtarışı (`page-facts.js`) böyük
  səhifədə vaxtla məhdud deyil.
- **«Toxunma» cümlələrinin xırdaları (`Instructions`):** söz siyahısı bitmir: «Closed: /x», «Protected/Internal/Hidden pages: /x»,
  «Şəxsi səhifələr: /x», «/x только для чтения» hələ qadağan sayılmır; əksinə «Проверь закрытие заявки на /x», «Test the restricted
  role on /x» sahibin istədiyi səhifəni bağlayır (kəşfiyyat qeydində adı çəkilir). `AskedArea.knowsTheWay` düymənin arxasındakı
  istənilən formanı yol sayır; bir ünvan qadağan olanda öz ünvanı açıq qalan sonrakı hissəyə görə də `form_parts` yazılmır.
- **Köhnə adın qaytarılması (`edit_form`):** addım yeni ünvandakı forma açıqkən kəsilsə, sayt köhnə adı rədd etsə və köhnə ünvanda
  boş forma göstərsə, «geri qayıtdı» sayılır; ad ünvanın sorğu hissəsindədirsə, yazı axtarılmır, adama deyilir.
- **Eyni formanın ikinci göndərilməsi və açar düymə.** Siyahı birinci yazıya `?page=1` kimi sorğulu link verirsə və ya sətir linksiz,
  skriptlə açılırsa, eyni yazını qaytaran sayt `record_checks`-də hələ «birini itirdi» sayılır (`RecordCheck.isAgain`).
  `role="switch"` düyməsi («Notify followers») formanın sahəsi kimi oxunmur, ona görə qərara da təsir etmir (`form-fields.js`).
- **Ayarlardakı qayda formaları (`NewRecordForms`):** ünvandakı «allow-list» tanınır, düymədəki «Add allow list rule» isə yox: sahib
  `/settings/rules` ünvanını istəsə, belə düymə qayda kimi sınanır.
- **Sətirdə «Sil» düyməsi «⋯» menyusunun arxasındadırsa,** `record_checks` silməni sınamır və bunu nəticədə demir.
- **Bir siyahı səhvi iki dəfə:** eyni səhvi `page_checks` (`unhealthy_page`) və `list_checks` (`rule_broken`) ayrı-ayrı tapıntı kimi
  deyə bilər; hakim onları birləşdirmir.
- **Disk qoruması yalnız `petek run`-dadır:** `petek test` və panel sübutun diskə sığıb-sığmadığını əvvəldən yoxlamır
  (`DiskGuard` yalnız `RunCommand.checkDisk`-dən çağırılır); ortaq başlanğıc yoluna keçməlidir.
- **Ölü düymələr və teq (`control_checks`, `markup_form`):** formanın öz düyməsi, sahəsi boş olan düymə və obyektin öz səhifəsi
  basılmır; siyahının üstündəki "Sil" təsdiqsiz işləyirsə, deyilmir. Menyunun susan düyməsi yalnız iki səhifədə susanda
  deyilir. Nüsxə brauzerə cookie, `localStorage` və `sessionStorage` keçir, `IndexedDB` yox: girişi orada saxlayan saytda
  düymələr qonaq kimi basılır. `markup_form` yalnız öz yazdığı brauzerdə baxır, başqa rolun səhifəsinə yox; `record_checks`
  eyni sahəyə yazdığı teqin itdiyini `record_wrong` kimi ayrıca deyə bilər. Zəng (WebRTC) və `Worker` nüsxədə
  açılmır, belə düymə "cavab verdi" sayılır; səhifə onlarla açılırsa, düymələri qiymətləndirilmir. Açılışda `GET` ilə açar yeniləyən
  sayt testerin girişini poza bilər. `ScenarioComposer`-in köməkçiləri `ControlSteps.kt` üçün açılıb; fayl bölünəndə daraldılmalıdır.
  Yalnız sorğusundakı altı rəqəmdən uzun nömrə ilə fərqlənən iki skript (`/load?id=100001` və `/load?id=100002`) eyni skript sayılır.
  Ünvanında nömrə olmayan mövcud obyektin formasında yalnız yuvarlaq məbləğ (100) və ya bir rəqəmli say doludursa, `markup_form` onu
  yeni forma sayır.
  Tarixi və ya seçimi dolu, mətni boş olan belə forma da yeni sayılır. Sayt yoxlamanın özünün yazdığı rəqəmi sahədə saxlayırsa,
  ikinci göndəriş "başqa obyektdir" deyə dayandırılır və nəticə "yoxlanmadı" olur.
  Forma göndəriləndən sonra addımın vaxtı bitsə, `markup_form` arxada nə qaldığını demir. `OnlyWayOut` hər oxunuşa ayrıca hədd qoyur:
  bir-bir bayt göndərən yerli proqram bağlantını sınaq bitənə qədər saxlaya bilər.
  Açılışda adi `POST` ilə məlumat oxuyan (gövdəsində səhifə,
  sıra və ya axtarış sözü olmayan) saytın düymələri qiymətləndirilmir. Özü hərəkət edən karuselin düymələri də. Cari şəhər və ya
  valyuta düymədirsə və adı siyahıda yoxdursa, səhvən ölü deyilə bilər. Nüsxənin yerli SOCKS qapısı parolsuzdur (Chromium SOCKS
  parolunu dəstəkləmir): nüsxə açıq olanda, ilk basışa qədər, bu maşının başqa istifadəçisi ondan keçə bilər; parollu HTTP qapısı
  bunu bağlayar. Səhifə açılanda özü başqa ünvana keçirsə,
  gedərkən göndərdiyi mesaj (`pagehide`) və qabaqcadan yüklədiyi səhifə (speculation rules) nüsxədən çıxa bilər: qapı ilk
  basışda bağlanır, marşrutlar isə bunları görmür. Bu müddətdə məlumat dəyişən `GET` və sual kimi oxunan yazma `POST`-u da keçə bilər; hər birini
  testerin öz səhifəsi açılanda onsuz da göndərib. WebSocket açan səhifədə səssiz düymə qiymətləndirilmir. Nüsxə maşının proksisindən adi `http` saytına da CONNECT ilə keçir, bəzi proksilər bunu rədd edir.
  Parolun gücünü göstərən zolaq, geri sayan saat və saat qurşağı hələ yoxlanmır.
- **Əmr sətrində sirr:** `SensitiveText` ünvan parametrlərini və JWT-ni gizlədir, amma `TOKEN=abc ./seed.sh` və
  `postgres://ad:parol@host` şəklini yox; belə `before_run` düşəndə sirr sübutda, loqda və `abortReason`-da görünür.
- **AI sayğacı:** `UsageMeter` telemetriya sayğacını qorumasız çağırır; provayder mənfi token sayı qaytarsa,
  `PETEK_TELEMETRY=local` olanda AI çağırışı xəta ilə bitər.
- **Qapının xırdaları:** `gate.sh review` "docs/TECH_DEBT" sözündən sonrakı mətni oxumur; `pre-push` sonu `/` ilə bitən
  layihə ünvanını tanımır (artıq rədd edir, buraxmır); `CodeRulesTest` `(?:(?:ə|a) fin)\\b` kimi düzgün şablonu da
  qaytarır.
- **Saxlanan sorğuların xırdaları:** `HeldSockets` çərçivələri növbə ilə soruşur: 30 boş çərçivəli səhifədə saxlamaq və
  buraxmaq təxminən 9 saniyə çəkə bilər (ümumi hədd lazımdır); `site_health` menyunu açanda çıxan skript xətası deyilmir.
- **`list_checks`, geri qayıdanda axtarış xanası:** xana yeni sözü göstərir, `value` atributu isə başqadırsa, brauzerin
  doldurduğu ilə saytın unutduğu ayrılmır və qiymətləndirilmir. Ayırmaq üçün səhifənin yenidən yüklənib-yüklənmədiyi bilinməlidir.
- **`list_checks`, sonuncudan sonrakı səhifə:** səhifənin boşluğu yalnız ayrıca sətirdəki `(0)` və ya `0 / 0` ilə deyilibsə, yaxud
  birinci səhifədə də tək `0` varsa (səbət nişanı), səhifə səhvən "boş" deyilir. Aralıqsız keçid sətri (`Previous12Next`) isə
  cümlə sayılır və səhifə qiymətləndirilmir.
- **Düşmən səhifədə yavaşlıq:** `WordMatching.fold` yüz minlərlə qarışıq vurğu işarəsində, `SiteNumbers.of` bir sətirdə on
  minlərlə ayrı rəqəmdə saniyələrlə işləyə bilər; söz uzunluğuna hədd qoyulmalı, rəqəmdən əvvəl yalnız iki işarəyə baxılmalıdır.
- **«Kəsilib» yoxlaması (`page-facts.js`, `clippedTexts`):** səhifənin altında qalan menyunun, yalnız işarələrə yığılmış
  menyunun, bir sətirlik bağlı menyunun, səhifənin yuxarısında gözləyən və `clip-path` ilə gizlədilən menyunun sözləri hələ
  də kəsilmiş sayıla bilər. Hündür sətirdə (şəkilli siyahı) və ya birbaşa `body`-də heçə sıxılmış ad, sondan başlayan
  sürüşən hissədə (`rtl`, `column-reverse`) ekrandan kənar kəsilmiş mətn isə deyilmir.
- **GraphQL sorğusunu mətn kimi yadda saxlayan sorğu (`GraphQlBodies.onlyAsks`):** adi ünvana göndərilən
  `{"name":"Mine","query":"query Q { a }"}` sual sayılır və saxlanmır; eyni açar iki dəfə və ya fərqli hərflə (`Query`) yazılanda
  yalnız biri oxunur. Sorğunun yanında saxlanmış dəyişikliyin `id`-si gedirsə, ona da baxılmır. `CHANGES` naxışı `mutation`
  sözündən dərhal sonra tərs xətt və ya BOM gələndə (JSON içində JSON) dəyişikliyi görmür. Testdə `C:\\` ilə bitən mətn bloku yoxdur.
- **`empty_form` və qeyd sahəsi:** siyahıya qeyd əlavə edən, amma sahəni təmizləməyən forma "qiymətləndirilmədi" sayılır;
  bunu ayırmaq üçün səhifə yenidən açılıb sahə bir də oxunmalıdır. `/.well-known` və `/-admin` ünvanı göstərişdən oxunmur,
  `/{id}/admin` isə `/admin` kimi oxunur; cəm qeyd adları ("Qeydlərinizi yazın") tanınmır. `double_click`: məbləğli forma
  qeydin öz səhifəsinə aparanda və `list` ayrıca verilibsə, siyahıya bir də baxılmır.
- **Mağazanın üç kartı** (stok yarışı, səbət və giriş, birdəfəlik kupon; Faza 19): universal yazılır və Pətəkin öz
  neytral saxta mağazası ilə (`testing/`, qayda 12) sınanır; sahibin demo mağazası yalnız sahibin öz yoxlamasıdır.
- **Sahibin işləri:** `petek` adının tutulması (GitHub, domen, npm, Maven); `brew`/`scoop` kanalları; demo saytlarda
  sahibin öz AI-ı ilə "Test et" (Faza 22: Pətək onlar haqda heç nə saxlamır, qayda 13); `:e2e:liveTest` (sahibin AI
  kvotası).
- **Hədəf saytın işləri** (Faza 0): test rejimi, test poçtu və OTP, `is_test`, təmizləmə endpointləri, `data-testid`;
  resept `docs/TARGET_CONTRACT.md`-dədir.
