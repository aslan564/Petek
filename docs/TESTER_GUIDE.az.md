# Testerlər üçün bələdçi: Pətəklə düzgün test

Bu bələdçi böyük, çoxmərhələli keçidləri (onlarla tester, yüzlərlə addım) Pətəkin öz imkanları ilə aparmaq üçündür.
Əsas fikir: Pətəkin üstündə ayrıca növbə, sayğac və generator skriptləri yazmayın. Onların gördüyü işin çoxu artıq
Pətəkin içindədir və orada sübutla, düzgün çıxış kodu ilə görülür.

Ssenari və ya Pətəkin ətrafında skript yazmazdan əvvəl oxuyun. `petek init` bu faylı layihənizə
`.petek/TESTING.az.md` kimi qoyur (ingiliscə: `.petek/TESTING.md`).

| Belə etməyin | Belə edin |
|---|---|
| hər testerə ayrı addım | hamıya bir addım: `actor: "employee[*]"` |
| düşən `run` addımını AI-yə ötürmək | axını düzəltmək; düşmənin özü tapıntıdır |
| nəticəni `grep` ilə və ya borunun kodu ilə oxumaq | Pətəkin öz çıxış kodu və `--json` |
| növbə faylları və shell dövrələri | bir suite faylı |
| `2026-12-06` kimi təqvim tarixi | `{date.today}`, `{date.plus_7}`, `{date.minus_3}` |
| dünənki məlumata güvənən ssenari | lazım olanı öz `setup`-ında quran ssenari |
| `week-6b.yaml`, `week-6c.yaml` | bir fayl, tarixçəsi git-də |

Ssenari formatı: [docs/PLAN.md](https://github.com/aslan564/Petek/blob/main/docs/PLAN.md) ("Ssenari formatı"). Tam nümunə:
[company-portal.yaml](https://github.com/aslan564/Petek/blob/main/docs/examples/company-portal.yaml).

## 1. Müstəqil işi bir addımda yazın

Bir addımın bütün aktorları eyni anda işləyir. Hər testerə ayrı addım yazsanız, onlar bir-birinin ardınca gedir.

Yanlış (30 addım, növbə ilə):

```yaml
steps:
  - {id: leave_01, actor: "employee[n=1]", run: {function: request_leave, args: {days: "3"}}}
  - {id: leave_02, actor: "employee[n=2]", run: {function: request_leave, args: {days: "3"}}}
  # ...
```

Doğru (bir addım, hamı birlikdə):

```yaml
steps:
  - {id: leave, actor: "employee[*]", run: {function: request_leave, args: {days: "3"}}}
```

- Hərənin öz qeydiyyatı, öz sorğusu, öz profili kimi bir-birindən asılı olmayan işlər bir addıma yığılır.
- Addımlar yalnız həqiqi asılılıq olanda ayrılır: rəhbər sorğunu təsdiqləməzdən əvvəl işçi onu yaratmalıdır.
- `parallel: true` sürət üçün deyil. O, aktorları eyni saniyədə başladır və yalnız yarış testlərinə
  (`only_one_succeeds`) lazımdır.
- Sayt sorğu limiti qoyursa `campaign.pacing` ilə tənzimləyin (`start_stagger_ms`, `max_parallel_actors`,
  `action_gap_ms`; sonuncu həm `do`, həm `run` addımlarında bir testerin sorğularını aralı saxlayır). Maşın bu qədər brauzeri daşımırsa `campaign.wave_size` testerləri dalğalara bölür.
  `petek capacity` bu maşının həddini deyir.

## 2. Təkrarlanan işi `run` ilə, yalnız mühakiməni `do` ilə yazın

`do` addımında hər hərəkətə AI qərar verir: yavaşdır, pulludur və nəticəsi AI-dən asılıdır. Formanı aç, doldur, saxla
kimi hər dəfə eyni olan iş kərpic olmalıdır: `target_profile.flows` altında öz adınızla axın, addımda
`run: {function: <ad>, args: {...}}`.

- Selektorları `target_profile.selectors` altında adlandırın və axında adla işlədin. Forma dəyişəndə bir sətir
  dəyişir, bütün ssenarilər yox.
- `wait_for` və `expect_url` addımlarına `fail: {reason, message}` yazın. Sahə tapılmayanda addım aydın səbəblə düşür.
  Saytın xətanı göstərdiyi yeri də yazın: `error: <selektor>`. Onda yeni xəta görünəndən təxminən 2 saniyə sonra
  gözləmə bitir, vaxtın axırına qədər getmir. Həmin yerdə yalnız xəta görünməlidir: orada 2 saniyə qalan
  "daxil oldunuz, bir an" yazısı da gözləməni bitirir.
- Saytın API-si başqa ünvandadırsa (`https://api.example.com`), onu `target_profile.api_prefix`-də tam yazın. Yoxsa onun
  `429` və `500` cavabları nəzərə alınmır; hesabat xəbərdarlıq edir və ünvanları göstərir.
- Düşən `run` addımını AI-yə ötürməyin. Sahə tapılmırsa bu, ya saytın dəyişməsi, ya saytın xətasıdır. Hər ikisini
  bilmək lazımdır. Düzəliş axının özündə edilir.
- Saytın kimisə içəri buraxmadığını yoxlamaq üçün (dayandırılmış şirkət, bloklanmış hesab):
  `run: {function: login, args: {expect: refused, message: "dayandırılıb"}}`. Qərarı kod verir: yalnız sayt öz xətasını
  göstərəndə keçir. `message` mütləq yazılsın: səhv parolu da sayt rədd edir. Vaxtın bitməsi və server
  xətası rədd sayılmır; server xətası hesabatda saytın qüsuru kimi yazılır. Düşən `login`-i skriptdə uğur kimi saymayın. Öz `login` axınınız həmin xətanı göstərməlidir: `fail: {reason: login_failed, error: <selektor>}`.
- Yalnız bu hallar `do` qalır: yolu əvvəlcədən bilinməyən iş, sərbəst axtarış, mətnin mənasına baxmaq.

## 3. Nəticəni Pətəkin çıxış kodundan oxuyun

`petek run` özü hökm verir:

| Kod | Mənası |
|---|---|
| 0 | keçdi |
| 1 | düşdü: addım və ya yoxlama keçmədi |
| 2 | başlamadı və ya dayandırıldı: konfiqurasiya, rədd edilən hədəf, yarımçıq run |
| 3 | qərarsız: heç nə düşməyib, amma bəzi yoxlamalar qərar verə bilməyib |
| 4 | bu kompüter götürmədi: yaddaş və ya disk çatmır; həmin run heç nə test etməyib, ssenaridə səhv yoxdur, başqa run da düşməyib |
| 130 | Ctrl+C ilə kəsildi |

Skriptdə kodu Pətəkdən dərhal sonra götürün. Əmri `grep`, `tee` və ya başqa əmrlə bitirsəniz, loqa o əmrin kodu düşür
və düşən keçid "rc=0" görünür.

```bash
petek --json run scenarios/week-1.yaml > week-1.json
rc=$?
echo "week-1 rc=$rc"
```

- Saymaq üçün loqu `grep` etməyin. `petek --json run ...` nəticəni bir JSON sənədi kimi verir, loqlar stderr-də qalır.
- Keçdi/düşdü sayı, hər addımın sübutu və gecikməsi `evidence/<run>/report/` altındadır: `index.html`, `summary.html`,
  `report.md`, `junit.xml`, `findings.sarif`. `petek run --ci` bu yolları çap edir.
- Eyni vaxtda gedən iki run-ın hər birinə ayrıca `PETEK_EVIDENCE_DIR` verin. Sonra `petek report <run|latest> --with <o biri qovluq>`
  ikisini bir səhifədə toplayır: `joined/<run>/index.html`. CI üçün hər iki run-ın `junit.xml` faylını verin.
- `petek --json findings <run|latest>` hər tapıntını addımı, sorğusu, cavabı və screenshot yolu ilə verir.

## 4. Növbəni suite faylı ilə qurun

Bir neçə ssenarini sıra ilə işlətmək üçün növbə skripti lazım deyil:

```yaml
suite:
  name: full-pass
scenarios:
  - week-0.yaml
  - {file: week-1.yaml, before_run: [["./reset-week-1"]]}
  - week-2.yaml
```

```bash
petek run suite.yaml
```

- Ssenarilər yazıldığı sıra ilə gedir, hamısı bir hesabata düşür, hər ssenariyə bir bölmə.
- `petek plan suite.yaml` bütün faylları birdən yoxlayır. `petek run` da bunu birinci ssenaridən əvvəl edir.
- Run dayandırılsa (ABORTED) və ya ssenari başlaya bilməsə, suite dayanır, əvvəlki nəticələr qalır. Əvvəldən
  başlamayın: `petek run suite.yaml --from week-2.yaml`.
- `before_run` shell deyil, arqument siyahısıdır və yalnız lokal və ya özəl hədəfdə işləyir. Sıfırdan fərqli kod
  qaytarsa run başlamır.
- Pətək bir dəlil qovluğunda bir anda bir run işlədir. İkinci run-ı eyni vaxtda eyni sayta buraxmayın: testerlər
  bir-birinin məlumatını pozar və nəticəyə etibar qalmaz.

## 5. Hər ssenari öz vəziyyətini özü qursun

Ssenari əvvəlki ssenarinin qoyduğu vəziyyətə güvənirsə, onu təkbaşına işlətmək olmur və bir həftənin xətası
sonrakıların hamısını sındırır.

- Lazım olan hər şey ssenarinin öz `setup`-ında qurulur: sahibin qeydiyyatı, şirkət, testerlərin qoşulması, lazım olan
  ilkin məlumat.
- Sıfırlama skripti ayrıca əl ilə yox, `before_run` ilə çağırılır.
- Bir ssenaridə şifrə və ya rol dəyişirsə, o dəyişiklik həmin ssenarinin içində qalmalıdır. Hesab fayllarını əl ilə
  bir-birinin üstünə yazmayın.

## 6. Bir ssenarinin bir versiyası olsun

- Düzəlişi faylın özündə edin, `-s`, `-t`, `-b` kimi yeni nüsxə açmayın. Tarixçə git-dədir.
- Tester sayını dəyişmək üçün faylı kopyalamayın: `petek run <fayl> --testers N`.
- İşlətməzdən əvvəl `petek plan <fayl>`: ssenarini yoxlayır, kim nə edəcəyini və təxmini AI xərcini göstərir.
  `upload` faylı `PETEK_UPLOADS_DIR`-də yoxdursa, bunu da əvvəlcədən deyir.
- Ssenaridə sabit təqvim tarixi yazmayın. Belə ssenari başqa gün işləyəndə tarix keçmişdə qalır və addım düşür.
  Əvəzinə `{date.today}`, `{date.plus_7}` (7 gün sonra), `{date.minus_3}` (3 gün əvvəl) yazın. Dəyəri run-ın başladığı
  günə görə hesablanır (`2026-12-15` formatında) və run boyu dəyişmir. Kərpicə arqumentlə verilir:
  `args: {from: "{date.plus_7}"}`, axında `{args.from}`.
- Saytın artıq bildiyiniz xətası run-ı hər dəfə qırmızı etməsin deyə keçməyən yoxlamanın yanında qeyd yazın:
  `known_issue: {id: "BUG-12", reason: "Ad yerinə nömrə çıxır", until: "2027-01-31"}`. Onda run «1 bilinən fərqlə» keçir,
  həmin addımdakı istənilən başqa xəta isə yenə qırmızı edir. Sayt düzələndə hesabat qeydi silməyi xatırladır, `until`
  günü keçəndə yoxlama yenidən qırmızı olur. Yanında səhifənin açıldığını göstərən qeydsiz bir yoxlama saxlayın. Qeyd
  yalnız yoxlamaya yazılır, `do` və `run` işinə yox.
- Bir run-ın öz mətnlərini təkrar keçidlərdən ayırmaq üçün `{pass}` işlədin.
- Fayl ixrac edən addımın özündə faylı da yoxlayın: `download: {name_matches: "\\.xlsx$", min_bytes: 1000, within_s: 15}`.
  Üç açarın hər biri buraxıla bilər. Hesabat gələn faylların adını yazır.
- `in_view: "İndi ödə"` və ya `in_view: "[id=pay]"` o vaxt keçir ki, istifadəçi onu səhifəni sürüşdürmədən görsün və üstünü heç nə
  örtməsin. `#` ilə başlayan selektor dırnaqda yazılmalıdır, yoxsa YAML sətrin qalanını şərh sayır.
  Yalnız çərçivənin (`<iframe>`) içində olan mətnə qərar verilmir: yoxlama «qərar verilmədi» ilə bitir.
- Addımda `screen: 390x844` yazılsa, həmin addım bu ölçülü pəncərədə (məsələn, telefon ölçüsündə) gedir; növbəti addımda pəncərə
  əvvəlki ölçüsünə qayıdır.
- `{url}` əvəzlənən yerdir; mətnin özünü yazmaq üçün `{{url}}` yazın. JSON-da heç nə dəyişmir.
- Çərçivənin (`<iframe>`: ödəniş formu, redaktor) içi oxunur, `visible_text` oradakı mətni tapır. Testerlər orada yalnız çərçivənin
  hostu saytınkı olanda və ya hədəf profilinin `allowed_hosts` siyahısında olanda klikləyir və yazır. `count` və axın
  selektorları çərçivəyə baxmır.
- Nəsə yaradan addımın yoxlamalarını `saved_once: {text: "... {pass}", within_s: 10}` ilə bitirin: şey iki dəfə
  saxlanıbsa və ya görünüb səhifə yenilənəndə itirsə, addım keçmir. Hər forma üçün
  `run: {function: empty_form, args: {page: /order, submit: "#send"}}` yazın: sayt boş formanı və ya
  səhv e-poçt ünvanını və ya səhv ədədi, qeydiyyat isə iki fərqli şifrəni qəbul edəndə keçmir (bir neçə sınaq hesabı
  açır). Giriş üçün `run: {function: wrong_login, args: {page: /login, submit: "#in"}}` yazın: heç nə yazmadan və ya səhv
  şifrə ilə girmək olanda keçmir. Dəyişikliyi saxlayan düymə üçün
  `run: {function: edit_form, args: {page: /orders, submit: "#save"}}` yazın: səhifə yeniləndikdən sonra dəyişiklik
  itirsə, keçmir. Köhnə qiymət sonra geri yazılır; `fields: numbers` ilə yalnız rəqəm dəyişdirilir, mətnə toxunulmur;
  `fields: own` ilə yalnız Pətəkin özünün yazdığı qeyd dəyişdirilir.
  Axtarış, süzgəc və ya sıralama üçün `run: {function: search_form, args: {page: /orders, submit: "#find"}}`
  yazın: nə seçilsə də siyahı eyni qalanda və ya qiymətlər səhv sırada olanda keçmir.
  Siyahı və ya cədvəl üçün `run: {function: list_checks, args: {page: /orders}}` yazın: siyahını sıralayır, süzür, axtarır və
  vərəqləyir; sətirlər səhifənin dediyi ilə düz gəlməyəndə keçmir (səhv sıra, süzgəcdə başqa status, səhv sayğac və ya cəm,
  iki səhifədə eyni sətir, səhifə yenilənəndə itən süzgəc). Saytda heç nəyi dəyişmir, silən, arxivləyən
  və ya boşaldan linkə basmır. Sətri yalnız öz adı və ya "Bax" linki ilə açır; canlı bağlantısı olan səhifəni bağlantısız
  yoxlayır. Səhifədə bir neçə siyahı varsa,
  özünüzünkünü göstərin: `list: "#orders"`; yalnız bəzilərini yoxlamaq üçün: `checks: "sort,filter"` (həmçinin `counts`,
  `search`, `paging`, `state`).
  Nəsə yaradan forma üçün
  `run: {function: double_click, args: {page: /orders, submit: "#send"}}` də yazın: düyməyə tez iki dəfə basanda iki
  şey saxlanırsa, keçmir. Düymə bir-birinə bənzər sətirlərin siyahısındadırsa və onun sətrində sahə yoxdursa, addım qərar
  vermir: yadda saxlanılanları tanımaq üçün mətn yoxdur. Mağaza üçün `run: {function: basket_checks, args: {page: /shop}}`
  yazın: səbəti doldurur, cəmini və saylarını yoxlayır, sonra boşaldır, heç vaxt ödəmir. Bir neçə addımlı forma üçün
  `run: {function: form_parts, args: {page: /join, submit: "#next"}}` yazın: geri qayıdanda yazılanlar itirsə, keçmir. Belə
  addımın arxasındakı formanı yoxlamaq üçün `page: "/join pass #next"` yazın.
  Heç nə etməyən düymələri tapmaq üçün `run: {function: control_checks, args: {pages: "/,/orders"}}` yazın: bu səhifələrin
  düymələrinə brauzerin atılan nüsxəsində basır, saytda heç nəyi dəyişmir. O an haqlı olaraq heç nə etməyə bilənlərə (sönük,
  artıq seçilmiş, "Sıfırla", boş formanın düyməsi) basmır, sayını addımda yazır. Saytın yazını yazı kimi göstərdiyini yoxlamaq üçün
  `run: {function: markup_form, args: {page: /notes, submit: "#save"}}` yazın (`list` aşağıdakı kimidir): formaya zərərsiz bir teq
  yazır; sayt ondan səhifənin hissəsini düzəldirsə, keçmir. Formanı göndərən hər kəs kimi qeyd yaradır; sayt teqi rədd etsə, üç dəfəyə qədər. Neçə dəfə göndərdiyi və qalanı hansı sözlə tapmaq addımda yazılır. Öz qaydaları olan səhifə (hədd, komissiya, cəm) üçün nə olmalı olduğunu yazın:
  `run: {function: form_trials, args: {page: /pay, submit: "#send", valid: "#amount = 100", trial_1: "refused | #amount = 9 | rule: Minimum 10", trial_2: "typed | #amount = 300 | shows: 306"}}`
  (9 rədd edilməli, 300 yazanda 306 görünməlidir). Düyməyə basandan sonra açılan forma üçün `page: "/bills press #pay"` yazın.
  `shows` mətni yeni olmalıdır: səhifədə forma doldurulmazdan əvvəl də olan mətn heç nə demir və yekunda bu yazılır.
  Yalnız boşluqdan ibarət və ya kənarında boşluq olan dəyər qoşa dırnaqda yazılır: `trial_1: 'refused | #name = "   "'`.
  Test komandasına aid olmayan e-poçt ünvanı və telefon nömrəsi heç vaxt yazılmır; buraxılan sınaqların adı yekunda göstərilir.
  Yeni qeydi formadan öz səhifəsinə, siyahıya və redaktə formasına qədər izləmək üçün yazın:
  `run: {function: record_checks, args: {page: /items/new, submit: "#save", list: /items}}`. Forma siyahının üstündə və ya
  yanındadırsa, `list` yazılmaya bilər. Kiməsə yazan forma (mesaj, cavab üçün ünvan) göndərilmir. Düyməsində yalnız "Göndər" yazılan
  forma da göndərilmir, əgər nə `list`, nə də ünvan (`/items/new`) onun qeyd yaratdığını göstərir: addım buraxılır. Yaratdığı birinci qeydi silmənin işlədiyini yoxlamaq üçün özü silir; qalanları saytda qalır, adları "Pətək" sözü ilə başlayır.
  Layihə başqasının yazısının üstünə yazan, bütün saytın ayarını və ya testçinin öz giriş məlumatını dəyişən formanı heç vaxt
  göndərmir, özünün yaratmadığı heç nəyi ləğv etmir, dayandırmır və pulunu qaytarmır. Yalnız özünün yaratdığını təsdiqləyir, rədd edir və ya bağlayır; belə forma yoxlanmalıdırsa, addımını bərpa edə bildiyiniz saytda özünüz yazın. Belə addım saytın nə etdiyini ayırd edə bilməyəndə buraxılmış sayılır, hesabat isə onu
  yoxlanmayanların arasında adı ilə göstərir.
- `direct_url` başqa testerin obyektini açır. Saytın özü başqa testerə siyahıda göstərdiyi qeyd açıqdır, ona görə Pətək onu icazə
  boşluğu saymır: hesabatda qeydin başqalarından gizli olub-olmadığını yoxlaya bilmədiyi yazılır.
- Ünvanını bilmədiyiniz obyekt üçün `page: "/>/events/*"` yazın: `/` səhifəsindəki siyahının birinci tədbiri açılır.
- Bir obyekt haqqında addım (`{event.order_created.id}`), həmin obyekti yaradan addım keçməyibsə, `creator_failed` səbəbi
  ilə buraxılır: baxmalı olduğunuz xəta yaradan addımdakı tək xətadır.

## 7. Sürəti və fərqi də ölçün

- Addımların açdığı hər səhifənin sürəti özü ölçülür və hesabatın "Səhifə sürəti" bölməsində görünür. Seçdiyiniz
  səhifələri hər ekran ölçüsündə ölçmək üçün `site_health` addımına `checks: perf`, görünüşü üçün `checks: look` yazın.
- `checks: mobile` ilə `site_health` telefonda bir-birinin üstünə düşən düymə, keçid və sahələri də bildirir. `page_checks`-in `privacy` yoxlaması açıq görünən parol
  sahəsini, bütöv yazılmış kart nömrəsini və əvvəlcədən işarələnmiş reklam razılığını tapır. Onun `plural`
  yoxlaması var ("1 items", yalnız ingiliscə səhifələr).
- Run-a saytın versiyasını verin (`petek run --release v1.4.2`), sonra `petek compare <run|latest>` əvvəlki run ilə
  tutuşdurur: nə sınıb, nə düzəlib, nə yavaşlayıb. Nəsə pisləşibsə çıxış kodu 1-dir.
- `visible_text` və `not_visible` mətni uzun sözün içində də tapır ("Soyad" içində "Ad"). Yalnız sözün özü lazımdırsa,
  məsələn, bir sahənin xəta mətni üçün, `exact: true` yazın.
- Canlı çatdırılma (bildiriş, elan) `wait_for` + `visible_text` + `latency_max` ilə ölçülür.
- Dayanıqlığı yoxlamaq üçün `petek run <fayl> --repeat 3`.

## 8. Run-dan əvvəl və sonra

Əvvəl:

1. `petek doctor`: mühit, hədəf, poçt, AI. `Warning:` sətirlərini oxuyun: `.env`-də adı səhv yazılmış ayar işləmir.
2. `petek capacity`: bu maşın neçə testeri daşıyır.
3. `petek plan <fayl>`: ssenari düzgündür, xərc məqbuldur.

Sonra:

1. Çıxış koduna baxın (bölmə 3).
2. `summary.html`-in üç rəfini oxuyun: saytda düzəldilməli, Pətək bacarmadı, bir insan baxmalıdır. "Pətək bacarmadı"
   rəfi saytın xətası deyil, testin boşluğudur.
   - `bot_check`: saytın qoruyucusu ziyarətçinin insan olub-olmadığını soruşub. Pətək 20 saniyəyədək gözləyir və bu yoxlamaya
     heç vaxt cavab vermir. Onun arxasında heç nə yoxlanmayıb, ona görə bu, saytın xətası deyil: test maşınının IP ünvanına stage
     mühitində icazə verilməsini xahiş edin.
   - Çox səhifədə təkrarlanan konsol xətası və ya uğursuz sorğu bir tapıntıdır: neçə səhifədə olduğuna baxın, sonra göstərilən
     nümunələrdən birini açın. Səhifələrin tam siyahısı addımın qeydlərindədir.
   - Test maşınının bağlantısı kəsilsə və ya dəyişsə, həmin vaxt alınmayan sorğular tapıntı kimi yazılmır.
   - Giriş bir dəfə alınmayıb ikinci cəhddə alınırsa, hesabatda birinci cəhd buraxılmış kimi görünür. Bu, saytın xətası deyil.
3. Dəlil yer tutur. `petek storage` nə qədər tutduğunu göstərir, `petek clean --older-than 7 --yes` köhnə run
   qovluqlarını silir, `PETEK_KEEP_DAYS` / `PETEK_EVIDENCE_MAX_GB` isə bunu hər `petek run`-dan sonra edir. Böyük keçidlərdə
   `PETEK_EVIDENCE=failures` (0.7.0-dan default): hər `do` addımının sonunda bir şəkil və səhifə ağacı, yıxılanda isə son qərarların səhifə ağacı və AI-ın gördüyü (`NNNN-prompt.txt`).

## 9. Ssenarisiz test

`petek test --target https://saytiniz` saytı kəşf edir, gördüklərindən ssenari yazır və onu işlədir.

- `--testers` yazmasanız, test 6 testerlə gedir, kompüterin yaddaşı az testerə çatırsa, daha azı ilə; neçə tester olduğunu ilk
  sətir deyir. Özünüz yazdığınız say çoxdursa, dərhal rədd olunur (çıxış kodu 4): daha kiçik say yazın və ya `--over-capacity`
  əlavə edin.
- `--max-pages N` kəşfiyyatçının bütün testdə oxuduğu fərqli səhifələrin sayıdır: ziyarətçi, bütün rollar və run-ın gedişi
  birlikdə. Saytın bir hissəsi əvvəl oxunsun deyə onun ünvanını verin (`--target https://saytiniz/shop`).
- Qaralama nəyi kənarda qoyduğunu və səbəbini deyir ("Left out, it deletes or closes something for good: ..."). Belə forma sizin
  test saytınızda göndərilə bilərsə, addımı əl ilə yazın.
- Xülasədə `robots.txt`-nin hansı səhifələri bağladığı məlum deyil yazılıbsa, saytınızın `/robots.txt` ünvanını açın: cavab 200
  və ya 404 olmalıdır. Sonra kəşfi təkrar başladın; o vaxta qədər yalnız ilk səhifə oxunur.
