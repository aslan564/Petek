# Pətək

**Pətək** çoxistifadəçili AI test platformasıdır. Bir veb tətbiqin üzərinə eyni anda çoxlu AI tester agenti
buraxır — hər biri öz təcrid olunmuş brauzer sessiyasında — onları real istifadəçi komandası kimi koordinasiya edir
(biri elan verir, iyirmi doqquzu onu görməlidir; iki nəfər eyni sorğunu eyni anda təsdiqləyir; işçi adminin
səhifəsini açmağa çalışır), baş verənləri modelin toxunmadığı saatla ölçür və hər hökmün sübutla — screenshot, DOM
oxunuşu, şəbəkə mübadiləsi və ya hədəfin öz test API-sinin cavabı ilə — dəstəkləndiyi hesabat yazır.

English: [README.md](README.md).

- **Məhsuldur, prompt deyil.** Pətək öz veb paneli, brauzer parkı, sübut bazası və hesabatı olan işləyən proqramdır.
  AI onun içində bir komponentdir, əksi yox.
- **Öz AI-ını gətir, hansı olursa olsun.** Pətək heç bir AI vendoruna bağlı deyil: agentlər sizdə olan AI ilə
  düşünür, login olduğunuz istənilən AI CLI (`.env`-də təsvir olunur, Codex, Gemini, OpenCode isə adla tapılır) və ya
  istənilən OpenAI-uyğun API (OpenAI, Grok, OpenRouter, Ollama, ...). Biri işləməsə, tapılan növbətisi cavab verir.
  Pətək model xərcini daşımır və məlumatınızı ikinci dəfə görmür.
- **Qərarı kod verir, model yox.** Vaxtı harness ölçür, assertləri kod yoxlayır, agent yalnız kodda yazılmış
  whitelist-dən hərəkət seçə bilər. Hansı AI-ın işlədiyi hökmün dəyərini dəyişmir.
- **Sizin istənilən saytınız.** Pətək heç bir konkret sayt üçün yazılmayıb: sayt data kimi təsvir olunur
  (`target_profile`), mühərrik heç bir saytı, şirkəti və ya sahəni adı ilə tanımır.

Müəllif: **Aslan Aslanov** · © 2026 **Kodcraft** · [Apache License 2.0](LICENSE) ilə açıq mənbədir.

---

## Mündəricat

1. [Niyə](#niyə)
2. [Necə işləyir](#necə-işləyir)
3. [Nə var](#nə-var)
4. [Sürətli başlanğıc](#sürətli-başlanğıc)
5. [Öz saytınızda istifadə](#öz-saytınızda-istifadə)
6. [Konfiqurasiya](#konfiqurasiya)
7. [Ssenarilər](#ssenarilər)
8. [Hədəf kontraktı](#hədəf-kontraktı)
9. [Veb panel](#veb-panel)
10. [Arxitektura](#arxitektura)
11. [Təhlükəsizlik](#təhlükəsizlik)
12. [Yol xəritəsi](#yol-xəritəsi)
13. [Sənədlər](#sənədlər)
14. [İnkişaf](#inkişaf)
15. [Lisenziya, ticarət nişanı və müəllif hüququ](#lisenziya-ticarət-nişanı-və-müəllif-hüququ)

---

## Niyə

Çoxistifadəçili və real-time xətalar bir adam saytı gəzəndə üzə çıxmır: alanların yarısına çatmayan elan, iki
menecerin eyni anda dəyişdiyi ticket statusu, birbaşa URL ilə keçilən icazə yoxlaması. Bunu əllə test etmək hər
buraxılışda otuz adam və otuz cihaz istəyir. Pətək adamları agentlərlə, cihazları təcrid olunmuş brauzer
kontekstləri ilə əvəz edir, testləri versiyalanmış ssenarilər kimi saxlayır və hər run-ı developerin üstündə işləyə
biləcəyi sübuta çevirir.

## Necə işləyir

```
┌──────────────────────────────────────────────────────────────┐
│ Ev sahibi AI (kod agentiniz: Codex / Gemini CLI / Cursor ...) │  rollar: kəşfiyyatçı, ssenari müəllifi, hakim, kök səbəb
│  Pətəkin skill paketini oxuyur, MCP / --json ilə çağırır       │  (yol xəritəsi Faza 11–12)
└───────────────┬──────────────────────────────────────────────┘
                │
┌───────────────▼──────────────────────────────────────────────┐
│ Pətək mühərriki + panel (deterministik, sübut əsaslı)         │  explore · plan · run · report · teardown
│  kimliklər · brauzer parkı · hadisə şini · saat · assertlər   │  hədəf profilləri · poçt/OTP mənbələri · oracle
│  sübut bazası (SQLite + fayllar) · üç mənbəli hakim · hesabat │
└───────────────┬──────────────────────────────────────────────┘
                │ LlmClient (strukturlu cavab, whitelist hərəkətlər)
┌───────────────▼──────────────────────────────────────────────┐
│ Sürü beyni: N tester agentinin `do` addımları                  │  layihənizin öz AI-ı, agent başına ölçülür
└──────────────────────────────────────────────────────────────┘
```

Test (paneldə **Test et**, `petek test` və ya MCP ilə `test_site`) kəşfiyyatçı ilə başlayır: o, saytın səhifələrini,
formalarını, əməliyyatlarını və giriş yollarını (qeydiyyat, giriş, dəvət, şirkət kodu və ya qonaq) öyrənir, kampaniya
isə yalnız onun tapdıqlarından yazılır, ona görə heç bir tester saytda olmayan şeyi gözləmir. Qaralama təsdiqlənir və
run olunur; özünüzün yazdığı kampaniya da eyni cür işləyir (`petek run scenarios/<kampaniya>.yaml`). Bir run:

1. **Kimliklər.** Orkestrator N deterministik tester yaradır (adlar, test domenində e-poçtlar, sirrin HMAC-ı ilə
   parollar, telefonlar, rollar, departamentlər, qeydiyyat rejimi). Agent öz kimliyini yalnız oxuyur.
2. **Brauzerlər.** Chromium serverləri yükə görə bölünərək qaldırılır; hər agent bir təcrid olunmuş kontekst alır, hər
   sessiyanın bütün Playwright çağırışları öz tək-thread dispetçerində icra olunur.
3. **Addımlar.** Deterministik `run` addımları (qeydiyyat, login, dəvətlə və ya şirkət kodu ilə qoşulma) hədəfin
   axınlarını data kimi icra edir; `do` addımları AI-dan bir dəfəyə bir whitelist hərəkəti istəyir, səhifənin
   nömrələnmiş snapshot-u ilə. Hərəkətdən sonra tester saytın cavabını gözləyir (ən çoxu 2 s), ona görə AI
   saytın dediyinə baxıb qərar verir. `emits` harness saatında t0 qoyur; hər alanda `wait_for` DOM-da t1 ölçür.
4. **Yoxlama.** Tipli assertlər (`visible_text`, `not_visible`, `count`, `saved_once`, `download`, `in_view`, `latency_max`,
   `http_status`, `only_one_succeeds`, `oracle`) kodla yoxlanır. Üç mənbəli hakim göndərənin etdiyini (A), alanın gördüyünü (B) və
   test API-nin dediyini (C) tutuşdurur; tapıntılar backend / çatdırılma-UI / araşdırılmalı kimi sinifləndirilir.
5. **Hesabat və təmizlik.** Markdown + HTML hesabat: addımlar, screenshot-lar, gecikmə paylanması, A/B/C ilə
   tapıntılar, uğursuz agentlər, `--repeat` üzrə stabillik, agent başına token və xərc. Test məlumatı test API ilə,
   yalnız `is_test` şirkətlərində silinir.

## Nə var

| Sahə | Bu gün |
|---|---|
| CLI | `panel` (default), `init`, `verify`, `doctor`, `dev`, `capacity`, `plan`, `smoke`, `run --repeat N --testers N --ci --swap-accounts --release`, `report`, `compare`, `findings`, `teardown`, `probe`, `mcp` |
| Veb panel | Təlimat, Kəşfiyyat, Ssenarilər (draft → təsdiq → dondurma, diff, triaj), Orkestrator tapşırıq matrisi, canlı Agentlər lövhəsi, Hesabatlar və stabillik |
| Kəşfiyyatçı | Sayt modelini üç fazada öyrənir (səhifələr, formalar, əməliyyatlar, rollar, realtime, naməlumlar), sahibə sual verir, test ideyaları çıxarır, kampaniya layihəsi yazır |
| Triaj | Run-ın sürprizlərini sistem bug / model boşluğu / ssenari xətası kimi ayırır və ssenari v2-ni diff kimi təklif edir |
| Hədəflər | Sizə məxsus istənilən sayt; nümunələr `docs/examples/`-də, e2e üçün fake kontrakt saytı (`testing/fake-target`) |
| Poçt / OTP | Mailpit catch-all qutusu və ya hədəfin test API-si (`PETEK_MAIL_SOURCE`); telefon OTP test API-dən |
| AI | Sizdə olan hansı olursa (`PETEK_LLM_PROVIDER=auto`): istənilən AI CLI (`PETEK_LLM_BIN` + `PETEK_LLM_ARGS`), Codex, Gemini və ya OpenCode CLI, Anthropic API və ya istənilən OpenAI-uyğun endpoint (OpenAI, Grok, OpenRouter, Ollama, LM Studio, vLLM) — retry, paralellik limiti, ölçmə və tapılan növbəti AI-a keçidlə bir `LlmClient` portu arxasında; `doctor` hansını, niyə seçdiyini və cavabın nə qədər çəkdiyini deyir |
| Sübut | SQLite (run, kimlik, addım, hadisə, qəbz, assert, tapıntı, istifadə) + artefakt faylları, hər qeydin ID-si var |
| Keyfiyyət qapıları | Kotlin warning = error, Spotless ilə ktlint, məcburi lisenziya başlıqları, Konsist arxitektura testləri, Kover, real Chromium ilə e2e |
| İzolyasiya | Hər tester öz brauzer kontekstində və öz thread-ində; kolleqalarını sirlərsiz tanıyır; paylaşılan dəyərlər write-once; hər build-də 1 000 testerlə (orkestrator), CI-da 5 000 tester və 30 real Chromium sessiyası ilə (60-a qədər ölçülüb) sübut olunur — [R01](docs/requirements/R01-concurrent-multi-agent-testing.md) |

## Sürətli başlanğıc

**Bir əmr.** Bir dəfə quraşdırın (aşağıdakı buraxılış paketi və ya `npx @aslanovaslan/petek`), sonra istənilən yerdən arqumentsiz
`petek` yazın. İlk dəfə brauzer hansı saytın test ediləcəyini soruşur və cavabı sizin şəxsi iş qovluğunuzda
(`~/.petek/workspace/.env`) saxlayır, sonra istənilən qovluqda sadəcə `petek` paneli həmin sayt üçün açır. Panel
**Quraşdırma** ekranı ilə açılır: sayt cavab verirmi, sahiblik (kopyalanan təsdiq sətri və "Yoxla" düyməsi), AI (bir
kliklə sınaq və hansı AI-ın işlədiləcəyi) və tester sayı; sonra "Təlimat" ekranında **Test et**: kəşfiyyatçı saytı öyrənir, ssenari yalnız onun
orada tapdıqlarından yazılır, təsdiqlənir və testerlərlə run olunur; heç bir ssenari faylı yazmırsınız. Testerlər
işləyərkən kəşfiyyatçı bildiyindən davam edir; tapdığı yeni şeylər növbəti run-ın ssenarisi olur, təsdiqinizi
gözləyən layihə kimi. Layihənin öz
`.env`-i (və ya `--env-file`, ya da CI-ın verdiyi kimi mühitdəki `PETEK_TARGET`) həmişə əvvəlki kimi birinci gəlir.

**Beş dəqiqəyə, tətbiqinizin yanında.** Node.js ilə: `npx @aslanovaslan/petek init --target https://staging.example.com` (`.env`,
`.petek/`, skill paketi və AI-nızın MCP qeydi), `npx @aslanovaslan/petek verify` (staging saytın sizin olduğunu təsdiqləyir), sonra
`npx @aslanovaslan/petek dev`: tətbiqin health ünvanını (`.petek/petek.yaml`-da `health_url`) gözləyir və paneli yanında açır. AI
layihənizin artıq istifadə etdiyidir (`PETEK_LLM_PROVIDER=auto`).

**npm.** Paketin adı `@aslanovaslan/petek`-dir (npm sadə `petek` adını başqa paketə çox oxşar sayıb rədd etdi):
`npx @aslanovaslan/petek <əmr>`, ya da bir dəfə `npm install -g @aslanovaslan/petek`, sonra `petek <əmr>`. Paketi
buraxılış dərc edir (Release workflow npm dərc workflow-unu işə salır, o da trusted publishing ilə daxil olur). Versiya npm-də
olmayana qədər buraxılış paketini işlədin, ya da bu repozitoriyanın nüsxəsindən: `cd launcher && npm install -g .`.

**Buraxılışdan (build də, JDK də lazım deyil).** [Releases](https://github.com/aslan564/Petek/releases) səhifəsindən
maşınınıza uyğun bundle-ı endirin: `petek-<versiya>-linux-x64.tar.gz`, `-linux-arm64.tar.gz`, `-mac-arm64.tar.gz` və ya
`-win-x64.zip` (hər biri öz Java runtime-ını və Chromium driver-ini daşıyır; `SHA256SUMS` yoxlama cəmləridir), başqa
maşın üçün `PATH`-də JDK 25 ilə işləyən `petek-<versiya>-any-jdk25.zip`. İstənilən yerə açın; hansı olursa olsun bir AI
olsun: login olduğunuz AI CLI və ya OpenAI-uyğun bir xidmətin API açarı (bax `.env.example`). Chromium-u Playwright ilk
istifadədə özü yükləyir.

```bash
tar xzf petek-0.12.2-linux-x64.tar.gz && cd my-site     # istənilən qovluq: Pətək saytın yanında işləyir, build-inin içində yox
cp ../petek-0.12.2-linux-x64/.env.example .env          # PETEK_TARGET doldurun (+ tam run üçün PETEK_TEST_TOKEN, PETEK_IDENTITY_SECRET)
../petek-0.12.2-linux-x64/bin/petek --version           # quraşdırılmış versiya (npx ilə bundle-ın yoxlama cəmi də)
../petek-0.12.2-linux-x64/bin/petek doctor              # hədəf siyasəti, hədəf, Chromium, poçt qutusu, test API, AI
../petek-0.12.2-linux-x64/bin/petek panel               # veb paneli çap etdiyi linklə açır: http://127.0.0.1:7070/?token=…
```

Windows-da başladıcı `bin\petek.cmd`-dir. Əlavə JVM seçimləri `PETEK_OPTS`-a yazılır. Arxivi `tar` ilə açın: o, faylların vaxtını
saxlayır. Pətəkin tez açılması üçün olan `lib/petek.aot` keşi (Linux və macOS) yalnız fayllar dəyişməyəndə işlənir; onsuz da
Pətək eyni işləyir, sadəcə bir az gec açılır.

**Node.js ilə (`npx`).** `@aslanovaslan/petek` npm paketi yalnız başladıcıdır: yuxarıdakı bundle-ı bir dəfə
`~/.petek/versions/<versiya>`-ya endirir, yoxlama cəmini yoxlayır və işə salır; başqa heç nə qurulmur.

```bash
cd my-site
npx @aslanovaslan/petek init --target https://staging.example.com   # .env, .petek/, skill paketi + AI agentiniz üçün MCP qeydi
npx @aslanovaslan/petek doctor
npx @aslanovaslan/petek panel
```

**Docker ilə.** `ghcr.io/aslan564/petek:<versiya>` (linux/amd64 və linux/arm64) Linux bundle-ının Playwright-ın rəsmi
image-i üstündə qurulmuş halıdır: Chromium və kitabxanaları içindədir; layihəni `/work` kimi mount edin (`.env`,
`scenarios/`; `evidence/` ora yazılır). Panel yalnız loopback-ə bağlanır, ona görə `--network host` lazımdır (Linux);
CI əmrlərdən və `--json`-dan istifadə edir. Test olunan layihə üçün hazır workflow: `docs/ci/github-actions.yml`.

```bash
docker run --rm -v "$PWD:/work" --env-file .env ghcr.io/aslan564/petek:0.12.2 doctor
docker run --rm -v "$PWD:/work" --env-file .env ghcr.io/aslan564/petek:0.12.2 --json run scenarios/my-site.yaml
docker run --rm -v "$PWD:/work" --env-file .env --network host ghcr.io/aslan564/petek:0.12.2 panel --no-open
```

**Mənbədən.** Tələblər: Gradle-ı işlətmək üçün JDK 21+ (build öz JDK 25 toolchain-ini yükləyir) və eyni AI; Docker
yalnız e-poçt kodları Mailpit ilə gələndə lazımdır (`docker compose up -d`, `PETEK_MAIL_SOURCE=mailpit`).

```bash
git clone https://github.com/aslan564/Petek.git && cd Petek
./gradlew :app:run                                     # .env hələ yoxdur: brauzer hansı saytın test olunacağını soruşur, sonra panel açılır
./gradlew :app:run --args="doctor"                     # hədəf siyasəti, hədəf, Chromium, poçt qutusu, test API, AI
```

Pətək yalnız sizin verdiyiniz saytı test edir. Heç bir konfiqurasiya olmayanda (burada `.env` yox, `--env-file` yox,
mühitdə `PETEK_TARGET` yox və iş qovluğunuzda hələ heç nə yox) `petek panel` bir sualı olan səhifə açır — hansı sayt
test olunsun — və cavab gələnə qədər başqa heç nə başlatmır: ünvan cavab verməlidir (işləməyən, bloklanan və ya yalnız
CDN-in xəta səhifəsini göstərən sayt səbəbi ilə rədd edilir), sonra `.env.example`-dən iş qovluğunuzun
`$PETEK_HOME/workspace/.env` faylına yazılır (default `~/.petek/workspace/.env`; test API tokeni, IMAP və ya Mailpit
üçün bu faylı sonra redaktə edin, quraşdırma ekranı onun yolunu göstərir) və panel həmin sayt üçün açılır. Layihənin
öz `.env`-i (`cp .env.example .env` edib əl ilə doldurmaq) varsa, həmişə o işlənir. Heç bir konfiqurasiya olmayanda MCP
serveri host AI-a sizdən soruşmağı deyir. Cavab verməyən sayt
(işləmir, bloklanıb, ünvan səhvdir) heç bir tester başlamazdan əvvəl olduğu kimi bildirilir, başqa bir şeylə əvəz
edilmir; heç bir ekran və ya nəticə uydurulmur. Pətəkin öz kontrakt saytı
(`testing/fake-target`, e2e dəstinin əvəzedicisi) Pətəkin özünü inkişaf etdirmək üçündür və yalnız açıq
konfiqurasiya ilə açılır:

```bash
./gradlew :testing:fake-target:run                     # http://127.0.0.1:18080, poçt API :18025
./gradlew :app:run --args="--env-file .env.fake-target doctor"
./gradlew :app:run --args="--env-file .env.fake-target run scenarios/contract-demo.yaml --testers 6"
```

Komanda sətri ilə, başdan sona:

```bash
./gradlew :app:run --args="capacity"                   # bu maşın neçə tester götürər (yaddaşdan çox olsa, run icazəsiz dayanır)
./gradlew :app:run --args="test --testers 6"           # əsas yol: kəşf et, tapılanlardan ssenari yaz, təsdiqlə, run et
./gradlew :app:run --args="report latest"
./gradlew :app:run --args="teardown --run <run_id>"    # test şirkətini sil (hər run-ın sonunda da edilir)
```

`petek test` panelin "Test et"-idir, paneli açmadan (`--target`, `--instructions`, kəşfiyyatçının sınaq toxunuşu üçün
`--allow-writes`, bütün test üçün `--max-pages`, `--max-minutes`, `--over-capacity`; `--json` sonunu bir sənəd kimi çap edir). Hər addımı özünüz
müəyyən etmək istəyəndə yazdığınız kampaniya `plan scenarios/my-site.yaml` ilə planlanır və
`run scenarios/my-site.yaml --repeat 3` ilə run olunur.

Çıxış kodları: `0` uğur, `1` tapıntı var, `2` konfiqurasiya xətası və ya dayandırılmış run, `3` run yalnız bəzi
yoxlamaların sübutu qərar üçün yetmədiyinə görə keçmədi (heç nə uğursuz olmadı; nəyin çatmadığı hesabatın "alət
boşluğu" rəfindədir), `4` bu kompüter run-ı götürmədi (eyni anda bu qədər testerə yaddaş və ya sübut üçün diskdə yer
çatmır: həmin run heç nə test etməyib və kampaniyada səhv yoxdur; eyni əmrin başqa run-ı uğursuz olubsa, kod `1`-dir),
`130` kəsildi. `run`-ın `--json` cavabında hər run-ın `abortReason`-ı onun niyə dayandığını deyir.

## Öz saytınızda istifadə

Pətək **kitabxana deyil, yanaşı işləyən alətdir (sidecar)**: onu saytınızın Maven, npm və ya Composer build-inə əlavə
etmirsiniz. Alət kimi qurulur (buraxılış bundle-ı və ya `npx @aslanovaslan/petek`, bax R15), saytın yanında işə salınır və saytın
URL-inə yönəldilir. `petek init` layihəni bir addımda hazırlayır: şablondan `.env` (bir daha toxunulmur),
`.petek/petek.yaml` profili, `.petek/SKILL.md` skill paketi (rollar: kəşfiyyatçı, ssenari müəllifi, hakim, kök səbəb),
repoda aşkarladığı AI kod agentləri üçün (və ya `--ai agents,cursor,gemini,copilot|all`) təlimat faylında işarəli
parça (kod agentlərinin çoxunun oxuduğu `AGENTS.md`, `.cursor/rules/petek.mdc`, `GEMINI.md`,
`.github/copilot-instructions.md`; əlavə olunur, təkrar çağırışda yenilənir, sizin mətninizin üstünə yazmır) və
layihənin MCP faylında `petek` serveri (`.mcp.json`, `.cursor/mcp.json`, `.gemini/settings.json`, `.vscode/mcp.json`).
`.env` və `evidence/` `.gitignore`-a düşür. **Sizin öz AI login-inizi** işlədir — BMAD layihədəki köməkçini necə
işlədirsə, elə: login olduğunuz AI alətini (və ya verdiyiniz API açarını) çağırır, modeli sizin planınız ödəyir; Pətək
müəlliflərinə heç nə göndərilmir.

Saytınızdan nə tələb olunur — testin dərinliyinə görə:

| İstədiyiniz | Saytınıza lazım olan | Necə |
|---|---|---|
| Yalnız oxu kəşfiyyatı: səhifələr, formalar, əməliyyatlar, sayt modeli, test ideyaları, ssenari qaralaması | Heç nə. Anonim səhifələr ziyarətçi kimi oxunur. | `.env`-də `PETEK_TARGET=https://saytiniz`, sonra `petek panel` → **Kəşf et** (yazma qutusu boş) |
| Rollarla, daxil olmuş kəşfiyyat | Verə biləcəyiniz hesablar, və ya Pətək-in tamamlaya biləcəyi özü-qeydiyyat | Qeydiyyat axını (e-poçt kodu üçün test poçtu, telefon OTP test API-dən) və ya sahibin verdiyi loginlər (Faza 10) |
| Tam kampaniyalar: 30 tester, qeydiyyat, OTP, assertlər, real-time yoxlamalar, teardown | [Hədəf kontraktı](docs/TARGET_CONTRACT.md): `X-Test-Token` arxasında `/test/...` API, `is_test` şirkətlər, catch-all poçt (Mailpit) və ya `GET /test/emails`; `data-testid`-lər faydalıdır, məcburi deyil | `PETEK_TEST_TOKEN`, `PETEK_MAIL_SOURCE`, `PETEK_IDENTITY_SECRET` doldurulur; `petek doctor` tam yaşıl olmalıdır |
| Production host | Açıq icazə `PETEK_ALLOW_PRODUCTION=true` (`PETEK_PRODUCTION_HOSTS`-dakı hostlar əks halda rədd edilir) | Yalnız kontraktı danışan staging ilə, və ya yalnız oxu |

**Yalnız öz saytınız, yalnız test hesabları.** Pətək (run-lar, qeydiyyatlar, kəşfiyyatçının rolları və sınaq toxunuşu)
yalnız sahibliyi təsdiqlənmiş sayta yazır: `petek verify` bir kod verir, onu ya `/.well-known/petek-verification.txt`
faylı, ya da `_petek-verification.<host>` DNS TXT qeydi kimi dərc edirsiniz (hər ikisində `petek-verification=<kod>`),
sonra yoxlayır. Kod dəqiq host üçündür (kiçik hərflə): `www.example.com` və `example.com` iki ayrı hostdur; fayl həmin
origin-dən başqa hosta yönləndirmə olmadan verilməlidir. Sübut 30 gün yadda qalır, `petek verify` onu yenidən yoxlayır.
`localhost`, loopback və daxili şəbəkə ünvanları təsdiq istəmir. Təsdiqlənməmiş sayt yalnız anonim ziyarətçi kimi
oxunur: kəşfiyyatçı və yalnız oxuyan **ziyarətçi run** — seçdiyiniz qədər ziyarətçi tester, hamısı eyni anda
(girişi olmayan sayt üçün kəşfiyyatçı özü belə ssenari hazırlayır); `petek verify` sübut yoxdursa 1, `petek run` başqa kampaniyanı rədd edəndə 2
kodu ilə çıxır və nəyin onu ziyarətçi run etmədiyini deyir. Pətəki öz pre-production
və ya staging nüsxənizə yönəldin, yalnız test hesabları işlədin, real istifadəçinin hesabını heç vaxt verməyin (ADR-0012).

**Test üçün qurulmuş sayt təsdiq istəmir.** Məşq və demo saytları hamının testinə açıqdır. Saytda
`/.well-known/petek-open-testing.txt` faylı və içində `petek-open-testing=yes` sətri varsa, ya da sayt Pətəkin öz
yoxlanmış siyahısındadırsa (onu heç bir ayar əvəz etmir), Pətək orada tam sınaq aparır. Eyni anda ən çoxu 10 tester olur,
proksiləriniz işlədilmir, saytın `robots.txt` faylının bağladığı səhifələrə girilmir; hesabat saytın sizin olmadığını və
nəyə görə test edildiyini yazır.

Sonra dövrə hər sayt üçün eynidir: `doctor` → `panel` → **Test et** (və ya `petek test`) → hesabat → tapıntıların
sübutlarını (`FindingBundle`, Faza 11) öz AI-nizə oxut və səbəbi kodunuzda düzəlt. Qaralamanı run-dan əvvəl oxumaq
istəyənlər eyni hissələri bir-bir keçir: kəşf et → kəşfiyyatçının suallarına cavab ver → qaralamanı ssenarilərə
göndər → təsdiqlə → run.

## Konfiqurasiya

Hər şey `.env`-dən (və ya `--env-file`) və mühitdən gəlir; real mühit dəyişənləri üstün gəlir. Fayl bu ardıcıllıqla
axtarılır: `--env-file`; cari qovluqdakı `.env`; `PETEK_TARGET` verilibsə yalnız mühit (CI); yoxdursa sizin şəxsi iş
qovluğunuz `$PETEK_HOME/workspace/.env` (`PETEK_HOME` default `~/.petek`). Onu panelin ilk sualı yazır; `evidence/`,
`scenarios/` və `targets/` də onun yanında olur. Sirlər `Secret` ilə gəzir, loga və AI-a düşmür. Yalnız `PETEK_TARGET`
məcburidir.

| Açar | Default | Məna |
|---|---|---|
| `PETEK_TARGET` | — | Test olunan sistem; hər kampaniyanın `campaign.target`-ini əvəz edir |
| `PETEK_TARGETS_DIR` | `targets` | Hədəf profilləri, hər sayta bir `targets/<ad>.yaml` (URL, `api_url`, production hostlar, poçt, `${VAR}` token və hesab referansları, giriş sırası, kampaniya profili); `PETEK_TARGET` profilin adı ola bilər, panel profili olan istənilən saytda run edir (bax `docs/examples/target-profile.yaml`) |
| `PETEK_UPLOADS_DIR` | `uploads` | Testerlərin fayl yükləyə biləcəyi yeganə qovluq: AI-nın `upload_file` aləti və flow-un `upload` addımı buradakı faylı adı ilə göstərir (`report.pdf`); maşının yolu, `..`, qovluqdan çıxan link və gizli fayl (`.env`, `.git/…`) rədd edilir |
| `PETEK_PRODUCTION_HOSTS` | — (yoxdur) | Hədəf kimi rədd edilən hostlar, əgər … |
| `PETEK_ALLOW_PRODUCTION` | `false` | … bu `true` deyilsə (qayda 8); testerin səhifəsi başqa production hostunu heç vaxt açmır və ora yazmır |
| `PETEK_ALLOWED_HOSTS` | — (yoxdur) | Hədəfin öz hostundan başqa testerlərin aça biləcəyi hostlar (giriş xidməti, e-poçt linkinin hostu); başqa hosta aparan səhifə geri qaytarılır. Hədəf profili öz `allowed_hosts`-unu əlavə edir |
| `PETEK_TEST_TOKEN` | — | Hədəfin `/test/...` API-si üçün `X-Test-Token`; boş = oracle yoxlamaları və teardown yoxdur |
| `PETEK_TEST_API_URL` | hədəf | `/test/...` API hədəfin origin-ində deyilsə onun baza ünvanı |
| `PETEK_MAIL_INBOX` | — | Sizin qutunuz (`test@sirket.example`): hər tester `test+<run>-<agent>@sirket.example` ilə qeydiyyatdan keçir; `PETEK_MAIL_DOMAIN`-i əvəz edir; `+`-u qəbul etməyən sayt hesabatda deyilir |
| `PETEK_IMAP_HOST` / `_PORT` / `_USER` / `_PASSWORD` / `_TLS` / `_FOLDER` | — / 993 / qutu / — / `true` / `INBOX` | `imap` mənbəyi o qutunu necə oxuyur (Jakarta Mail/Angus); parol `Secret`-dir |
| `PETEK_MAIL_SOURCE` | `mailpit` (`petek init`-in və ya quraşdırma ekranının yazdığı təzə `.env`-də `manual`) | `mailpit`, `test-api` (`GET /test/emails`, token lazımdır), `imap` (öz qutunuz) və ya `manual` (hər kodu paneldəki "Kodu daxil et" pəncərəsinə özünüz yazırsınız; kəşfiyyatçının 1–3 sessiyası üçün; daha çox testerli run əvvəlcədən xəbərdarlıq alır) |
| `PETEK_ORACLE` | `test-api` (təzə `.env`-də `none`) | `none` test API-si olmayan saytda hər oracle yoxlamasını "N/A (no oracle)" edir |
| `PETEK_MAILPIT_URL` | `http://localhost:8025` | Mailpit API |
| `PETEK_MAIL_DOMAIN` | `petek.test` | Test kimliklərinin e-poçt domeni |
| `PETEK_IDENTITY_SECRET` | `$PETEK_HOME/identity.secret` (`~/.petek`) | Test parollarının derivasiyası **və** `petek verify`-ın verdiyi sahiblik kodunun açarı (≥ 16 simvol). Eyni saytı test edən hər maşında eyni olsun: başqa açar başqa kod verir və dərc olunmuş sübut artıq uyğun gəlmir |
| `PETEK_LLM_PROVIDER` | `auto` | `auto`, `cli`, `codex-cli`, `gemini-cli`, `opencode-cli`, `anthropic-api`, `openai-compat`, `none`; `auto` mühitdəki ayar və açarlara, layihənin AI işarəsinə (`AGENTS.md`, `GEMINI.md`) və `PATH`-dakı agent CLI-lərinə görə seçir, qalanlarını ehtiyat saxlayır, heç nə tapmasa sizin yerinizə vendor seçmir, `doctor` səbəbini deyir |
| `PETEK_LLM_MODEL` | alətin öz modeli | Model; boş olanda alət və ya provayder necə qurulubsa o işləyir; `anthropic-api` və `openai-compat` üçün məcburidir |
| `PETEK_LLM_BIN` | — | İşlədiləcək AI CLI (`cli`), və ya `codex-cli`, `gemini-cli`, `opencode-cli` üçün başqa binar |
| `PETEK_LLM_ARGS` | — | Yalnız `cli`: onun arqumentləri, `{model}`, `{effort}`, `{system}`, `{schema}`, `{schema_file}` ilə; söhbət STDIN-ə gedir |
| `PETEK_LLM_ENV_UNSET` | — | AI alətinin mühitindən çıxarılan dəyişənlər, `NAME` və ya `PREFIX*`. `PETEK_*` heç bir alətə çatmır; Gemini və OpenCode yalnız sistem dəyişənlərini və öz login-lərini görür |
| `PETEK_LLM_BASE_URL` | — | OpenAI-uyğun endpoint: OpenAI, Ollama (`http://localhost:11434/v1`), Groq, Mistral, OpenRouter, LM Studio |
| `PETEK_LLM_API_KEY` | — | `anthropic-api` / `openai-compat` açarı; `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, `XAI_API_KEY`, `OPENROUTER_API_KEY`, `GEMINI_API_KEY` alias-dır |
| `PETEK_LLM_STRUCTURED` | `schema` | `schema`, `json_object`, `prompt`; rədd edilən rejim özü bir pillə aşağı düşür |
| `PETEK_LLM_EFFORT` | dəstəkləyəndə `low` | Düşünmə səviyyəsi (Codex CLI, `cli`-nin `{effort}`-u; `openai-compat`-da `reasoning_effort`) |
| `PETEK_LLM_CONCURRENCY` | avtomatik | Bütün agentlər üzrə eyni anda AI çağırışı (1–64). Yazılmayıbsa 6 ilə başlayır və testerlər növbə gözlədikcə artır: API ilə 24-ə, CLI provayderi ilə nüvələrin sayına görə 6–12-yə, bu kompüterdəki modellə 6-ya qədər. Yazılıb-yazılmamasından asılı olmayaraq, provayder limitə görə rədd edəndə say yarıya enir və yavaş-yavaş geri qayıdır |
| `PETEK_LLM_TIMEOUT` | `240` | Bir AI çağırışının saniyə ilə limiti, keçəndə dayandırılıb yenidən cəhd edilir (10–3600); suallara `PETEK_LLM_BIN` körpüsü ilə insan cavab verəndə artırın |
| `PETEK_LANGUAGE` | `auto` | AI-ın sizin üçün nə dildə yazdığı (kəşfiyyatçının sualları və ideyaları, testerlərin xülasələri, triaj): `auto` sizin öz təlimat və ssenarilərinizin dilini izləyir, ya da `English` kimi ad |
| `PETEK_BROWSER_HEADLESS` | `true` | `run --headful` bunu üstələyir |
| `PETEK_BROWSER_TOPOLOGY` | `shared-server` | və ya `per-session` |
| `PETEK_BROWSER_LOCALE` | `az-AZ` | testerlərin brauzerinin saytdan istədiyi dil, məsələn `en-US`; bir neçə dilli sayt bu dildə açılır |
| `PETEK_BROWSER_IGNORE_TLS_ERRORS` | `false` | etibarsız sertifikatları qəbul et (self-signed staging, trafiki yenidən imzalayan proxy); `doctor` açıq olduğunu göstərir |
| `HTTPS_PROXY`, `HTTP_PROXY`, `NO_PROXY` | - | maşının öz proksisi (şirkət şəbəkəsi); brauzer də, linklərin birbaşa yoxlaması da ondan keçir, testerin `PETEK_PROXIES` ünvanı ondan üstündür |
| `PETEK_CORRELATION_HEADER` / `PETEK_TRACE_LOG` | `false` / — | Testerlər `X-Petek-Correlation-Id` göndərir (CORS icazə verməlidir); saytın logunda tapıntının ID-si olan sətirlər paketinə düşür (`petek findings`, MCP `get_finding_bundle`) |
| `PETEK_TELEMETRY` | `off` | `local`: yalnız sayğaclar (AI çağırışları, tokenlər, provayder və tester qrupuna görə run-lar) `evidence/telemetry/usage.jsonl`-a; məzmun yoxdur, heç yerə göndərilmir |
| `PETEK_KEEP_DATA` | `false` | `true` hər run-dan sonra (`petek run` və panel) test şirkətini saxlayır, `--keep-data` kimi; sonra `petek teardown --run` silir |
| `PETEK_OVER_CAPACITY` | `false` | `true` hər run-a (`petek run`, `petek test` və panel) kompüterin yaddaşının götürdüyündən (`petek capacity`) çox testerlə başlamağa icazə verir, `--over-capacity` kimi; yoxsa belə run brauzer açmadan dayanır ki, kompüterin yaddaşı bitməsin (`campaign.wave_size` testerləri kiçik dalğalarla işlədir) |
| `PETEK_EVIDENCE_DIR` / `PETEK_DB` | `evidence` / `evidence/petek.db` | Sübut, hesabat, log və bazanın yeri |
| `PETEK_EVIDENCE` | `failures` | Addımın diskdə nə saxladığı: `minimal` (son şəkil; səhifə ağacı və AI-ın promptu yalnız yıxılan əməliyyatda), `failures` (son şəkil və səhifə ağacı; yıxılanda son 3 qərarın promptu da), `standard` (0.6.0-ın saxladığı: hər əməliyyatın şəkli, ilk və son səhifə ağacı; promptlar `failures` kimi), `full` (hər əməliyyatın şəkli, ağacı və promptu). `PETEK_SCREENSHOTS`-u (`every_action`/`step_end`) əvəz edir; o, tək olanda hələ işləyir |
| `PETEK_IGNORE_KEYS` | — | Env faylındakı öz `PETEK_` adlarınız: `plan`/`run` onları naməlum ayar kimi xəbərdarlıq etməsin; vergüllə, `*` istənilən sonluq üçün (`PETEK_OWN_*`) |
| `PETEK_KEEP_DAYS` / `PETEK_KEEP_RUNS` / `PETEK_EVIDENCE_MAX_GB` / `PETEK_KEEP_FAILED_DAYS` | — | Hər `petek run`-dan sonra yoxlanan sübut limitləri: günlərdən köhnə, son run-lardan artıq və ya ölçünü aşan run qovluqları silinir, əvvəl ən köhnəsi (yıxılan run-lar daha uzun qala bilər); saxlanmış, gedən və hər ssenarinin son bitmiş run-u qalır. Boş və ya 0: limit yoxdur (Disk yeri bölməsinə baxın) |

## Ssenarilər

Kampaniya YAML faylıdır: testerlər kimdir, necə qeydiyyatdan keçir, nə edir və nə doğru olmalıdır. Deterministik
olan hər şey `run` addımıdır (hədəfin axınlarından kod icra edir); yalnız mühakimə tələb edən `do` addımıdır.

```yaml
campaign:
  name: contract-demo
  testers: 30
  roles: {admin: 1, manager: 5, employee: 24}
  departments: [IT, HR, Satış, Maliyyə, Əməliyyat]
  registration: {invite: 15, company_code: 14}
  budget: {max_steps_per_agent: 60, max_minutes: 40}
setup:
  - {id: owner_signup, actor: admin, run: register_owner}
  - {id: seed,         actor: admin, run: seed_company}
  - {id: join,         actor: "employee[*] | manager[*]", run: register_and_login}
steps:
  - id: announce
    actor: admin
    do: "'Pətək test' başlıqlı elan dərc et"
    emits: announcement_created
  - id: receive
    actor: "employee[*] | manager[*]"
    wait_for: announcement_created
    assert:
      - visible_text: {text: "Pətək test", within_s: 30}
      - latency_max: {ms: 5000}
```

`target_profile` saytın özünü təsvir edir: yollar, selektorlar, qeydiyyat/login axınları, bağlanacaq overlay-lər, API
prefiksi və yaradılan ID-lərin haradan oxunduğu. `docs/examples/company-portal.yaml` axınları kontraktdan fərqlənən
saytı tamamilə bu yolla (kodsuz) təsvir edir, `scenarios/contract-demo.yaml` kontrakt saytını. Tam format, aktor qrammatikası, şablonlar və assert
növləri: [docs/PLAN.md](docs/PLAN.md) ("Ssenari formatı") və [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

**Yalnız ekranı yox, bazanı da yoxlamaq.** `db` yoxlaması addımın bazaya həqiqətən nə yazdığını sizin öz bazanızdan
soruşur, `db_checks` isə run-ın sonunda bir dəfə testerlərin bazada qoyduğu hər şeyi yoxlayır:

```yaml
    assert:
      - db:
          source: employee            # .env-də PETEK_SQL_URL_EMPLOYEE (sirr)
          query: "select status, hire_date from employees where lower(email) = lower(:email)"
          params: {email: "{self.email}"}
          expect: {rows: 1, equals: {status: ACTIVE}, matches: {hire_date: "^\\d{4}-\\d{2}-\\d{2}$"}}
          within_s: 20                # gec gələn yazı (növbə): hər saniyə yenidən soruşulur
db_checks:
  - name: every tester is active
    source: auth
    query: "select count(*) as n from users where status = 'ACTIVE' and email like '%@petek.test'"
    expect: {equals: {n: 30}}
```

Yalnız bir `select` göndərilir, hər dəyər parametr kimi bağlanır, sorğu yalnız-oxu tranzaksiyasında gedir və geri
qaytarılır (yazan select-i PostgreSQL özü rədd edir), 5 s və 100 sətir limiti ilə, yalnız loopback və ya özəl hədəfin
loopback və ya özəl baza hostuna. Hər yoxlama sübut kimi `NNNN-db.json` saxlayır (sorğu, dəyərləri, sətirlər — parol,
token, secret və hash sütunları `***` — və fərqlər); hər `db_checks` öz sətri və JUnit test case-idir. Cavab verməyən
baza yoxlamanı uğursuz yox, qeyri-müəyyən (inconclusive) edir.

**Artıq bildiyiniz xəta.** Keçməyən yoxlamanın yanındakı qeyd dediyiniz günə qədər run-ı yaşıl saxlayır, başqa hər xəta
isə yenə qırmızı edir:

```yaml
    assert:
      - visible_text: {text: "Satış şöbəsi"}
        known_issue: {id: "BUG-12", reason: "Ad yerinə nömrə çıxır", until: "2027-01-31"}
```

Testerlərin təkrarladığı adi işi (formanı aç, doldur, saxla) bir dəfə **kərpic** kimi yazmaq olar: `target_profile.flows`
altında öz adınızla axın; addım onu AI-sız və arqumentlə işlədir:

```yaml
target_profile:
  flows:
    create_ticket:
      params: [title]
      steps:
        - goto: /tickets/new
        - fill: {selector: "#title", value: "{args.title}"}
        - click: "#save"
        - pause: 2            # saniyə; sorğular arasında vaxt istəyən sayt üçün
        - wait_for: {text: "{args.title}"}
steps:
  - {id: tickets, actor: "employee[*]", run: {function: create_ticket, args: {title: "Printer {self.agent_id}"}}}
```

## Hədəf kontraktı

Pətək ən yaxşı hədəf **test rejimi** verəndə işləyir: `X-Test-Token` arxasında `/test/...` API (OTP kodları,
şirkətlər, seeding, oxunma qəbzli elanlar, ticketlər, bildirişlər, isteğe bağlı poçt), `is_test` şirkətlər və sabit
`data-testid`-lər. [docs/TARGET_CONTRACT.md](docs/TARGET_CONTRACT.md) bunu müəyyən edir; `testing/fake-target` icra
edir. Test API olmadan səhifə və şəbəkə
yoxlamaları yenə işləyir, oracle yoxlamaları buraxılır, teardown mümkün olmur (yol xəritəsi bunu sübut səviyyələri
ilə birinci dərəcəli rejim edir).

## Veb panel

Arqumentsiz `petek` (və ya `petek panel`) yalnız loopback-ə bağlanan Ktor serveri qaldırır və brauzeri açır. Ekranlar:
**Quraşdırma** (bir dəfə tamamlanana qədər ilk ekran: sayt cavab verirmi, kopyalama və "Yoxla" düyməli sahiblik
sübutu, bir kliklə AI sınağı və AI seçimi: konfiqurasiya faylına yazılır, panel yenidən başlamadan işə düşür, bu
kompüterin tutum tövsiyəsi ilə tester sayı),
**Təlimat** (hədəf, sadə dildə təlimat, tester sayı, büdcə; **Saytlar**: test etdiyiniz bütün saytlar, hər biri öz
ayarları ilə, panel yenidən başlamadan burada əlavə olunur və seçilir; **Test et**: kəşf edir, tapılanlardan ssenari yazır,
təsdiqləyir və run edir, və ya eyni hissələr bir-bir; "Avtomatik bölgü"nü söndürməsəniz, rolları və giriş yollarını
kəşfiyyatçı tapır), **Kəşfiyyat** (kəşfiyyatçı canlı: fazalar, sayt
modeli, tapıntılar, cavablanacaq suallar), **Ssenarilər** (versiyalar, YAML, diff, təsdiq/dondurma, triaj),
**Orkestrator** (addım zolaqları × agentlər matrisi, zaman xətti), **Agentlər** (screenshot-lu canlı lövhə),
**Hesabatlar** (tarixçə, xərc, stabillik). GET olmayan sorğular hər başlanğıcda yaranan `X-Petek-Token` tələb edir;
yad `Host`/`Origin` başlıqları rədd edilir.

## Hesabatlar, CI və AI-nız üçün tapıntılar

Hər run `evidence/<run>/report/`-a yazır: `index.html` və `report.md` (detal qatı: hər addım, sübutu, gecikmə, xərc),
`summary.html` (müştəri qatı: qısa cümlələrlə bir səhifə, üç rəf — *saytda düzəldilməli*, *Pətək bacarmadı*, *bir insan
baxmalıdır*; bir neçə testerin gördüyü və ya bir neçə ekranda görünən problem bir sətirdir, meta description-u olmayan
səhifə isə run-ı qırmayan məsləhətdir), `share.html` (screenshot-lar içində tək fayl; AI provayderi, model və sübut səviyyələri ilə, göndərmək
üçün), `junit.xml` (hər tester və addım bir test kimi) və `findings.sarif` (tapıntılar code scanning üçün). Hesabatın PDF-i
(`report.pdf`) istədiyiniz anda testerlərin işlətdiyi eyni Chromium ilə çap olunur (əlavə kitabxana yoxdur): panelin
Hesabatlar ekranında **PDF** və ya `index.html`-də **PDF yüklə** (panel onu həmin anda çap edir; diskdən açılan
hesabatda isə `petek report <run|latest> --pdf` çap etdikdən sonra açılır). İki sübut qovluğunun run-ları
`petek report <run|latest> --with <qovluq>` ilə bir hesabatda toplanır. Versiyalar da müqayisə olunur: run
başlayanda saytın versiyasını adlandırın (`petek run --release v1.4.2` və ya paneldə "Saytın versiyası"), sonra
`petek compare <run|latest>` (və ya Hesabatlar ekranında **Müqayisə**) run-ı ssenarinin əvvəlki run-ı, adlı run və ya
versiya (`--baseline`) ilə tutuşdurur və `compare-<baseline run>.html`, `.md` yazır: sayt nəyi sındırıb, nəyi düzəldib, nə hələ də
sınıqdır və nəyi yavaşladıb (canlı çatdırılma, testerlərin açdığı səhifələr və deterministik `run` addımları; AI addımının vaxtı əsasən AI-ın özünündür).
Ssenari səhifələrin görünüşünü çəkibsə (`site_health`, `checks: look`; draftlar ziyarətçi səhifələrini hər ekranda
çəkir), **Görünüş** bölməsi hansı səhifənin hansı ekranda fərqli göründüyünü əvvəl, indi və fərq şəkilləri ilə
göstərir; tarix, saat, run-ın öz mətnləri və öz-özünə dəyişən hissələr tutuşdurulmur, `target_profile.visual.mask`
(və ya saytda `data-petek-mask`) daha çoxunu gizlədir. Dəyişən görünüş göstərilir, pisləşmə isə yalnız `--visual fail`
ilə sayılır (docs/adr/0014). Nəsə pisləşibsə çıxış kodu 1-dir (CI üçün). `petek run --ci` JUnit və
SARIF yollarını çap edir, Markdown hesabatı GitHub job summary-yə əlavə edir; şablonlar: `docs/ci/github-actions.yml`,
`docs/ci/gitlab-ci.yml`. `petek --json findings <run|latest>` (və MCP `get_finding_bundle`) kodlaşdıran AI-nıza hər
tapıntını addımı, sorğu və cavabı, oracle cavabı və screenshot yolu ilə verir ki, səbəbi kodunuzda axtarsın.

### Disk yeri

Addımın nə saxladığını `PETEK_EVIDENCE` təyin edir (default `failures`: hər addımın son şəkli və səhifə ağacı, yıxılanda
isə son qərarlarda AI-ın gördüyü də, `NNNN-prompt.txt`); şəkillər JPEG-dir. `share.html` yalnız yıxılan addımların
şəkillərini içində saxlayır (`petek report <run> --share-full` hamısını qoyur). Run-dan əvvəl Pətək sübutun həcmini
təxmin edir və disk çatmırsa dayanır (`--over-capacity` davam etdirir); disk az qalanda (1 GB-dan az) gedən test yalnız
minimumu saxlayır. `petek storage` sübutun nə qədər yer tutduğunu və ən böyük run-ları göstərir; `petek clean
--older-than 14 [--keep-runs N] [--max-size GB] --yes` köhnə run qovluqlarını silir (`--yes` olmadan yalnız siyahını
göstərir); `petek keep <run>` run-u qoruyur. `PETEK_KEEP_DAYS`, `PETEK_KEEP_RUNS`, `PETEK_EVIDENCE_MAX_GB` (və
`PETEK_KEEP_FAILED_DAYS`) ilə eyni iş hər `petek run`-dan sonra özü olur; default olaraq heç biri qoyulmayıb. Gedən run, saxlanmış
run və hər ssenarinin son bitmiş run-u (`petek compare`-in bazası) heç vaxt silinmir, run-ların qeydləri bazada qalır.
Linklərdəki sirlər (`?token=…`, `code=`, JWT) hər addımda, tapıntıda və hesabatda `***` kimi saxlanır və göstərilir.

## MCP serveri və `--json`

Eyni use-case-lərin ev sahibi AI üçün iki üzü daha var (ADR-0009, R10). `petek mcp` stdio üzərindən Model Context
Protocol serveridir (əl ilə yazılmış JSON-RPC, əlavə kitabxana yoxdur; `initialize`, `ping`, `tools/list`,
`tools/call`); `petek init` onu layihənin MCP faylında `petek` serveri kimi, Pətəkin özünün başladığı kimi qeyd edir
(PATH-da `petek`, `npx @aslanovaslan/petek init`-dən sonra `npx -y @aslanovaslan/petek@<versiya> mcp`, yoxsa paketin öz başladıcısı). Alətlər: `list_targets`,
`get_capacity`, `test_site` (əsas yol, `wait` ilə: kəşf et, tapılanlardan ssenari yaz, təsdiqlə və run et), `get_test`,
`cancel_test`, `explore_site` (`wait` ilə), `get_exploration`, `cancel_exploration`, `list_unknowns`, `answer_unknown`,
`compare_explorations`, `generate_scenario`, `list_scenarios`, `get_scenario`, `diff_scenarios`, `get_run_plan`,
`approve_scenario`, `freeze_scenario`, `run_campaign` (`wait` ilə), `cancel_run`, `list_runs`, `get_run_status`,
`get_findings` (A/B/C mənbələri və sübut id-ləri), `get_finding_bundle` (kök səbəb üçün tapıntı addımı, sorğusu, cavabı və screenshot-u ilə), `get_evidence` (screenshot və ya capture-un tam yolu), `get_triage`,
`run_triage`, `get_stability`, `compare_runs` (run-ı ssenarisinin əvvəlki run-ı və ya versiyası ilə müqayisə), `teardown`.
Sessiya `petek mcp --allow-writes` ilə başlamayıbsa yalnız oxudur: test, run,
təsdiq, teardown və yazma ilə kəşfiyyat rədd edilir; hədəf siyasəti hər yerdəki kimi tətbiq olunur. Hər nəticə panelin
JSON-unu mətn və strukturlu məzmun kimi daşıyır; uğursuzluq panelin mesajı ilə `isError` nəticəsidir. Konfiqurasiya
yoxdursa server yenə əl sıxışmasına cavab verir, hər alət isə ev sahibi AI-yə hansı saytın test ediləcəyini sizdən
soruşmağı deyir.

`petek --json <əmr>` `doctor`, `init`, `verify`, `test`, `plan`, `run`, `report`, `compare`, `findings`, `teardown`, `capacity`,
`probe` və `smoke` üçün stdout-a bir JSON sənəd çap edir (loglar stderr-də qalır; uğursuzluq adi çıxış kodu ilə
`{"error": ...}`), skriptlər və CI üçün.

## Arxitektura

Gradle modullarında feature-əsaslı clean architecture: hər imkan `features/<ad>`-dır, içində `domain` (saf Kotlin:
model, portlar) → `application` (use-case-lər) → `infrastructure` (Playwright, Ktor, Exposed, SDK-lar). Asılılıqlar
port vasitəsilə, konstruktor injection ilə; `app/` yeganə composition root-dur; DI framework yoxdur. `e2e/`-dəki Konsist
testləri qat qaydası pozulanda build-i dayandırır.

| Modul | Məsuliyyət |
|---|---|
| `core/domain`, `core/sqlite` | ID-lər, harness saatı, `Secret`, `TargetPolicy`; sübut qovluğu başına bir SQLite bazası |
| `features/campaign` | Kampaniya modeli, aktor qrammatikası, şablonlar, validasiya, hədəf profili və axınlar |
| `features/identity` | Deterministik kimlik reyestri |
| `features/browser` | Təcrid olunmuş Playwright sessiyaları, snapshot-lar, real-time nəqliyyat aşkarı, yarış sübutu |
| `features/llm` | `LlmClient` portu, agent CLI profilləri (`.env`-dən istənilən alət, Codex, Gemini, OpenCode), Anthropic və OpenAI-uyğun API adapterləri, retry/limit/ölçmə/ehtiyat dekoratorları |
| `features/agent` | Hərəkət whitelist-i, qərar protokolu, agent dövrəsi, hədəf axınları üzrə `run` funksiyaları |
| `features/mail`, `features/oracle` | Poçt mənbələri və hədəfin test API-si |
| `features/verification` | Tipli assertlər və yarış hökmləri |
| `features/orchestration` | Run həyat dövrü, hadisə şini, planlayıcı, watchdog, teardown, canlı lövhə |
| `features/evidence`, `features/reporting` | Sübut bazası; üç mənbəli hakim, stabillik, hesabatlar |
| `features/explorer`, `features/scenarios` | Sayt modeli və layihələr; versiyalı ssenarilər və triaj |
| `features/dashboard`, `features/capacity` | Veb panel; tutum tövsiyəsi |
| `app`, `testing/fake-target`, `e2e` | CLI və montaj; kontrakt saytı; arxitektura və e2e testləri |

Detallar, diaqramlar və modul cədvəli: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Qərarlar: [docs/adr](docs/adr).
Tələb-tələb arxitektura: [docs/requirements](docs/requirements).

## Təhlükəsizlik

- Yazmaq üçün saytın sahibliyi təsdiqlənməlidir (`petek verify`: `/.well-known/petek-verification.txt` faylı və ya
  `_petek-verification.<host>` DNS TXT qeydi; `localhost` və özəl şəbəkə təsdiqsiz keçir). Təsdiqsiz sayt yalnız
  oxunur, `petek run` exit 2 ilə imtina edir; test üçün qurulmuş açıq saytlar istisnadır. Yalnız sahibi olduğunuz pre/stage saytı, yalnız test hesabları; real
  istifadəçi hesabı heç vaxt.
- Sirlər (`PETEK_TEST_TOKEN`, API açarları, test parolları) `Secret` dəyərləridir: heç vaxt loglanmır, AI-a
  göndərilmir; agent `{self.password}` yazır, harness əvəz edir.
- Production hostlar açıq icazə olmadan rədd edilir; oracle yazıları və teardown yalnız `is_test` şirkətlərinə toxunur.
- AI alətsiz, MCP serversiz, settings-siz və sessiya yaddaşı olmadan işləyir; proseslər shell-siz başladılır; mühit
  təmizlənir.
- Panel yalnız loopback-ə bağlanır, yazılar üçün hər başlanğıcda yaranan token istəyir, yad origin-ləri rədd edir.
- Dialoq mətnləri və səhifə mətni sübuta və AI-a çatmazdan əvvəl sirlərdən təmizlənir.

Təhlükə modeli, nəzarətlər və zəiflik bildirmə: [SECURITY.md](SECURITY.md).

## Yol xəritəsi

Faza 0–7 (MVP, kəşfiyyatçı, triaj, veb panel) icra olunub. [docs/PLAN.md](docs/PLAN.md)-dəki "Pətək 2" planı:

| Faza | Məqsəd |
|---|---|
| 8 | Bünövrə düzəlişləri; lisenziya, `workspace_id`, edition portları, opt-in telemetriya |
| 9 | Provayder-agnostik AI qatı: `PETEK_LLM_PROVIDER=auto`, generic CLI agentləri, OpenAI-uyğun HTTP |
| 10 | Hədəf profilləri, giriş zənciri (test şirkəti → öz hesablar → özü qeydiyyat → anonim), IMAP və manual OTP, sübut səviyyələri |
| 11 | Alət üzü: MCP server və `--json` CLI — istənilən ev sahibi AI Pətəki idarə edə bilsin |
| 12 | Skill paketi (`petek init`), paylanma (Docker, CLI, `petek dev`), CI rejimi, paylaşıla bilən hesabatlar |
| 13 | Universal hədəf modeli: şirkət anlayışı isteğe bağlı, sərbəst rollar, kor test naxışları |
| 14 | Ekosistem: stack başına kontrakt kitləri, log körpüsü, regressiya baseline-ları, hosted sürü (ödənişli) |

## Sənədlər

| Sənəd | Nə var |
|---|---|
| [docs/PLAN.md](docs/PLAN.md) | Plan: məqsəd, əhatə, dizayn qərarları, ssenari formatı, fazalar, uğur meyarları (universal və müqavilə saytının e2e meyarları) |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modullar, asılılıq qaydaları, run həyat dövrü, agent dövrəsi, hədəf axınları, kəşfiyyatçı, panel, təhlükəsizlik |
| [docs/requirements](docs/requirements) | Hər tələb üçün bir arxitektura sənədi: modullara, testlərə və ADR-lərə izlənə bilirlik |
| [docs/adr](docs/adr) | Arxitektura qərar qeydləri 0001–0011 |
| [docs/TESTER_GUIDE.az.md](docs/TESTER_GUIDE.az.md) · [EN](docs/TESTER_GUIDE.md) | Düzgün test: sürətli və etibarlı böyük keçidlər, qaçılmalı səhvlər; `petek init` onu layihənizə `.petek/TESTING.az.md` kimi qoyur |
| [docs/TARGET_CONTRACT.md](docs/TARGET_CONTRACT.md) | Hədəfin test rejimində nə verməli olduğu |
| [SECURITY.md](SECURITY.md) · [CONTRIBUTING.md](CONTRIBUTING.md) · [AGENTS.md](AGENTS.md) | Təhlükəsizlik siyasəti; töhfə qaydaları; bu repoda AI kod agentlərinin izlədiyi qaydalar |

## İnkişaf

```bash
./gradlew build                 # kompilyasiya, unit testlər, ktlint, lisenziya başlıqları, arxitektura testləri, örtük
./gradlew spotlessApply         # formatlama və yeni fayllara lisenziya başlığı
./gradlew e2eTest               # fake target + real Chromium: panel, 30 testerli contract demo, e2e modulu, 30 sessiyalı izolyasiya sübutu
./gradlew :e2e:liveTest         # real AI provayderi (planınızı və ya açarınızı işlədir)
```

Kod bazasını sağlam saxlayan qaydalar (mümkün olan yerdə build məcbur edir): Kotlin warning-lər xətadır; hər mənbə
faylı lisenziya başlığı daşıyır; domain kodu framework import etmir; application kodu infrastructure import etmir;
infrastructure-ı yalnız `app` bağlayır; mock kitabxanası yoxdur (fake-lər `testFixtures`-dadır); testlər cümlə kimi
adlanır; yeni kitabxana sahibin təsdiqini istəyir; hər commit-dən əvvəl `./gradlew spotlessApply build` keçməlidir. Tam
siyahı: [CONTRIBUTING.md](CONTRIBUTING.md). Branch-lar: `main` buraxılış branch-ıdır (Release workflow-u üstündə əl
ilə, versiya ilə başladılır və bundle-ları, image-i, npm başladıcısını dərc edir); `develop` inteqrasiya branch-ıdır;
`petek-mvp` və `petek-mvp-o6tpsw` MVP tarixçəsi kimi saxlanır. CI heç bir push-da işləmir; qapı lokal `./gradlew build`-dir.

## Lisenziya, ticarət nişanı və müəllif hüququ

Müəllif hüququ © 2026 **Kodcraft**. Müəllif: **Aslan Aslanov**.

Pətək **Apache License, Version 2.0** ([LICENSE](LICENSE)) ilə açıq mənbədir: onu istifadə edə, kopyalaya, dəyişə və
yaya bilərsiniz, kommersiya məqsədi ilə də, bir şərtlə ki lisenziyanı və qeydləri ([NOTICE](NOTICE)) saxlayasınız. Hər
mənbə faylı Spotless-in məcbur etdiyi başlığı daşıyır. "Pətək" Kodcraft-ın ticarət nişanıdır, lisenziya onun adına və
loqosuna hüquq vermir (6-cı bölmə). Töhfələr xoş gəlir: [CONTRIBUTING.md](CONTRIBUTING.md).
