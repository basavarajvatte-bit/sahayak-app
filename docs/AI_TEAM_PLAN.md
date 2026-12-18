# AI Team (Sarvam + Claude) - Phase 1 + 2: Research aur Architecture

Date: 18 Dec 2026. Status: **approval ka intezaar. Abhi koi code nahi likha.**

## 1. Research: kya verify hua (official docs se)

| Cheez | Jawab | Bharosa |
|---|---|---|
| Indus app ki public API? | **Nahi mili.** Indus sirf chat app hai (iOS/Android/web) jo Sarvam 105B par chalta hai. Koi developer access mention nahi. Private endpoint/scraping nahi karenge. | Pakka |
| Sarvam endpoint | `POST https://api.sarvam.ai/v1/chat/completions` | Docs se |
| Sarvam auth | `Authorization: Bearer <key>` ya `api-subscription-key: sk_...` | Docs se |
| Sarvam models | `sarvam-105b` (128K context, reasoning/agent kaam), `sarvam-105b-conversations` (32K, baatcheet). Hum `sarvam-105b` lenge. | Docs se |
| Sarvam request | OpenAI jaisa: `model`, `messages`, `max_tokens` (default 2048), `temperature`, `stream`, `response_format` (`json_object` / `json_schema`), `reasoning_effort` | Docs se |
| Sarvam response | `choices[0].message.content`, `usage.prompt_tokens`, `usage.completion_tokens` | Docs se |
| Sarvam max output | **Plan par depend**: Starter 4,096, Pro 16,384, Business 128,000 tokens | Docs se. Bada risk, neeche dekho |
| Sarvam price | Input Rs 10 / 1M tokens, output Rs 25 / 1M (intro price, 2026 ke end tak) | Docs se |
| Sarvam rate limit | Number kisi page par nahi mila | **Unclear** |
| Claude endpoint | `POST https://api.anthropic.com/v1/messages` | Docs se |
| Claude headers | `x-api-key` (ya Bearer), `anthropic-version`, `content-type: application/json` | Docs se |
| `anthropic-version` value | Docs ka example `2026-10-21` | **Pehle live test se pakka karenge** |
| Claude models | Fable 5.2, Opus 5.5, Sonnet 5.5, Haiku 5.5. Price (input/output per 1M, USD): $8/$40, $4/$20, $2/$10, $0.10/$0.50. API ID jaise `claude-sonnet-5-5` | Pricing page par ID likhi nahi mili, **live test se pakka karenge** |
| Claude body/usage/429 details | Is research me page se nahi mile | **Build se pehle dobara dekhenge** |

Dono API alag format ki hain (Claude me `system` alag field, Sarvam me messages ke andar), isliye har ek ka apna adapter hoga.

## 2. Sabse bada faisla: spec server maangti hai, aap phone par ho

Spec me Node + Postgres + React server hai. Aapke paas computer aur server nahi, aur Sahayak ek Android app hai. Meri salah:

**Version 1 poori Sahayak app ke andar chalegi (Kotlin).** Orchestrator, dono adapter, memory, dashboard sab app me. Keys Android Keystore me (jaise Gemini key abhi hai), repo me kabhi nahi. Koi hosting kharcha nahi, koi deploy nahi.

| | App ke andar (salah) | Alag server |
|---|---|---|
| Aapke liye setup | Sirf 2 key + 1 GitHub token app me | Server rent, deploy, domain: phone se bahut mushkil |
| Kharcha | Sirf API ka | API + hosting |
| Key suraksha | Keystore me (abhi jaisa) | Server par, thodi behtar |
| Tests chalana | GitHub Actions me | Server sandbox me |
| Baad me server | Adapter alag rakhenge, to aasani se shift ho sakta hai | |

Trade-off: phone band/offline ho to discussion ruk jaati hai (resume ho sakti hai).

## 3. Architecture (A-L)

**A/B. System design.** Ek `AiTeam` orchestrator. Dono AI ek doosre se seedhe nahi bolte; sab orchestrator se guzarta hai.
```
Aap (AI Team screen)
   |
Orchestrator --- Budget Guard, Round Limiter, Cancel
   |-- SarvamAdapter  (sarvam-105b)
   |-- ClaudeAdapter  (Messages API)
   |-- ProjectMemory  (SQLite) + Retrieval
   |-- GitHubReader   (read-only) / GitHubProposer (branch + PR, sirf aapki manzoori par)
   |-- ReviewEngine   (dono ke findings milana)
   |-- DecisionEngine (comparison + final report)
   '-- UsageLog       (tokens, kharcha)
```

**Flow (spec ka step 1-12):** Task -> Sarvam proposal -> Claude review -> Sarvam jawab -> Claude 2nd review -> (zarurat ho to aur round, max 5, aap badal sakte hain) -> final report. Dono ek raay ho jayein aur koi bada issue baaki na ho to jaldi ruk jaata hai.

**C. Technology.** Kotlin (app jaisa), OkHttp/HttpURLConnection (pehle se), `org.json` validation, SQLite (Android me built-in), Keystore (`SecureStore` pehle se hai). Spec ke Node/React/Prisma/Zod ki jagah isliye ki app ke andar wo nahi chalte. Naya library zaroori nahi.

**D. API feasibility.** Dono official API se possible. Indus app seedha nahi, Sarvam ka model API se. Jab tak live test na ho, "kaam karta hai" nahi kahenge.

**E. Database (SQLite).** `projects`, `tasks`, `messages` (task, round, agent, JSON), `decisions`, `memory_items` (summary, decisions, bugs, pending), `usage` (provider, in/out tokens, cost), `proposals` (files, status: proposed/approved/rejected), `test_results`.

**F. Code structure (app/src/main/java/com/sahayak/app/aiteam/).**
`AiTeamActivity` (screen), `Orchestrator`, `Protocol` (JSON envelope + validation, pure logic), `SarvamAdapter`, `ClaudeAdapter`, `ProviderAdapter` (common interface), `ProjectMemory`, `Retrieval`, `GitHubReader`, `GitHubProposer`, `ReviewEngine`, `DecisionEngine`, `BudgetGuard`, `UsageLog`. Pure logic ke unit tests alag.

**G. Screen (frontend).** Ek screen, tabs: Discussion timeline, Sarvam, Claude, Final report, Code proposals, Tests, Memory, Usage/Cost, Settings (keys, GitHub, rounds, budget). Upar "abhi kaun bol raha hai + round", Stop, Retry, Approve, Reject buttons. Phone ke liye bani.

**H. Security.**
- Keys sirf Keystore me, logs me kabhi nahi.
- GitHub token pehle **read-only**. Likhne ke liye alag token, sirf PR/branch ke liye.
- AI ka code kabhi apne aap chalta nahi; sirf proposal. Main branch par seedha kuch nahi, fayle delete nahi.
- AI ko sirf jo file task ke liye zaroori ho wahi bheji jaati hai.
- Prompt injection: repo/web ka text "data" ke tag me jaata hai, instruction nahi.
- Galat/adhoora JSON: reject + ek retry, phir saaf error.
- Sirf ek AI bola to report me likha jayega "sirf X ne jawab diya".

**I. Roadmap.** (spec ke 13 phase, app ke hisaab se)
1. Research (ye document) 2. Architecture (ye document) 3. Skeleton + Settings + Keystore 4. Sarvam adapter + live test 5. Claude adapter + live test 6. Orchestrator (rounds, JSON protocol, cancel, budget) 7. Project memory 8. Screen 9. GitHub read-only, phir PR proposal 10. Code review engine 11. Tests (mock AI) + security 12. APK release (GitHub Actions) 13. End-to-end test aapke phone par.
Har phase ke baad aapko dikhaunga; saath hi adhoori cheez bataunga.

**J. Kharcha (andaza, unverified).** Ek bada task (Sarvam 2 jawab + Claude 2 review, ~50k input, ~15k output tokens): Sarvam lagbhag Rs 1 se kam, Claude Sonnet 5.5 lagbhag $0.2 (~Rs 15-20). Yani **ek task Rs 5-25 ke aaspaas**. Pehle hi budget limit (jaise Rs 100/din) lagayenge. Sarvam ka plan aur Claude ke credits aapko lene honge (main kuch khareed nahi sakta).

**K. Deployment.** Naya APK GitHub Actions banata hai (jaise abhi). Server nahi. Aap PR merge karenge to Releases me aayega.

**L. Risks.**
1. Sarvam **Starter plan me max 4,096 output tokens**: bade code files ek jawab me nahi aayengi. Hal: file ko tukdon me maangna, ya Pro plan.
2. "Tests chalaye" phone par nahi ho sakta. Tests GitHub Actions me chalenge, aur sirf wahi "pass" likha jayega jo sach me pass hua.
3. Model IDs / `anthropic-version` / rate limits docs me adhoore: live test se pakke honge.
4. Phone par kam memory/battery: background me lambi discussion kat sakti hai. Resume feature rahega.
5. Dono AI ki galat raay: isliye har cheez "verified / unverified" mark hogi.
6. Kharcha badhna: budget guard hard stop.

## 4. Aapse manzoori chahiye
1. App ke andar banana (server nahi): theek?
2. Sarvam ka kaunsa plan hai (Starter/Pro)? Isse code ki size tay hoti hai.
3. Claude API key aur Sarvam API key ready hain?
4. Default budget aur max rounds (5) theek?
