# MailAI — Codebase Map

> Verified from workspace files. Unknowns/unverified runtime behaviors are explicitly marked `(unconfirmed)`.

## Tech Stack & Build
- **App ID:** `com.nexo.mailai` (`namespace = "com.example"` in `:app` for template resource safety)
- **Gradle / Toolchain:** AGP `9.1.1` (built-in Kotlin), Kotlin `2.4.21`, KSP `2.3.14`, Hilt `2.61`, Compose BOM `2026.06.01`, Firebase BOM `35.1.0`, Room `2.7.0`, DataStore `1.1.7`, Retrofit `2.12.0`, OkHttp `4.10.0`, Navigation Compose `2.8.9`, Coil `2.7.0`, `kotlinx-serialization-json` `1.8.1`, `play-services-auth` `21.3.0`.
- **Single Version Source:** `version.json` at repo root (`activeChannel`, `stable`, `beta`, `minSupportedVersionCode`, `history`). `:app/build.gradle.kts` reads `versionCode`, `versionName`, and `BUILD_CHANNEL` directly from it.
- **Root Gradle Tasks:** `validateAppVersion` (Git history/tag/monotonic `versionCode` check) and `generateChangelog` (`CHANGELOG_STABLE.md`, `CHANGELOG_BETA.md`).
- **Signing Safety:** AI Studio `signingConfigs` in `app/build.gradle.kts` are untouched. GitHub Actions applies CI-only signing via `gradle/ci-signing.init.gradle.kts`.

## Module & Folder Map (18 Modules)
| Module | Role |
|---|---|
| `:app` | Entry point (`MailAiApplication`, `AppCheckInitializer`, `MainActivity`, `MailAiApp`), `POST_NOTIFICATIONS` + `ReminderReceiver`, `MailSyncWorker` (G5 Daily Briefing + outbox flush + Chat deep-link via `EXTRA_OPEN_TAB`), adaptive `NavigationBar`/`NavigationRail` + List-Detail shell, contextual Drawers, Hilt root. Firebase project `gen-lang-client-0017548430`. |
| `:core:common` | Pure Kotlin: `AppDispatchers`, sealed `AppError`, `GUEST_ACCOUNT_ID`/`isGuestAccountId`, `runCatchingCancellable`, `isAuthError`, `safeId`, `SecretRedactor`, `EmailTextSanitizer`, `formatMailTimestamp`, `MailSafetyRules` (phishing heuristic, smart card cue, VN translation heuristic, NL query check, follow-up classifier, attachment warning, `stripMarkdownForPlainText`, `formatAiError`). |
| `:core:model` | Pure Kotlin immutable models: `MailModels.kt` (`MailMessage` incl. `replyToEmail`, `unsubscribeUrl`/`Mailto`/`OneClick`) & `AiModels.kt` (`ChatConversation`, `ChatMessage` incl. `variants`/`activeVariantIndex`, `ChatMessageVariant`, `PromptTemplate`, `PhishingAssessment`, `SmartCardData`, `PreSendCheckResult`, `SmartReplySuggestion`, `AppPreferences` incl. `dailyBriefingEnabled`/hours). |
| `:core:designsystem` | Dark-first M3 theme (`MailAiTheme.kt`, bundled Plus Jakarta Sans / Inter / JetBrains Mono `.ttf`), `SharedChrome.kt` (`MailAiTopPillBar`, `AccountAvatar`, `SenderAvatar`, `MintBadge`, `MailAiDrawerPillItem`, `MailAiBottomBar`, `MailAiNavRail`, `EmptyStateView`). |
| `:core:database` | Room v7 (`MailAiDatabase` with `MIGRATION_1_2`..`MIGRATION_6_7`: `thread_ai_cache`, `prompt_templates`, `chat_messages.variantsJson`/`activeVariantIndex`, `AccountDao.upsertAndMigrateGuestData` incl. prompt templates, `ThreadAiCacheDao`, `PromptTemplateDao`), `UserPreferencesDataSource` (incl. `DAILY_BRIEFING_*`, `LAST_BRIEFING_SLOT_KEY`), `WebSearchKeyStore`, `DatabaseModule`. |
| `:core:network` | `GmailApiService` (Retrofit v1 + `AccountTokenProvider`), `GmailMimeCodec` (parses `From`, `Reply-To`, `List-Unsubscribe`), `NetworkResilience` (`RetryPolicy`, `ApiException`, `HarnessFreeLimit`, `SseStreamReader`, `parseOpenAiChunkError`), `NetworkModule`. |
| `:feature:auth:{api,impl}` | Multi-account OAuth2 via `Identity.getAuthorizationClient` (`openid`, `email`, `profile`, `gmail.modify`), `AuthRepository.isReady` initial load signal, automatic migration of `GUEST_ACCOUNT_ID` data on sign-in, `SignInScreen`, `AccountSwitcherDialog`. |
| `:feature:inbox:{api,impl}` | Account-scoped Gmail cache, labels, search, G7 Natural-Language Gmail Search (`"Hiểu theo AI"` via `AiTextHelper` + editable query card), G6 Follow-up badges (`"Cần trả lời"` / `"Chờ phản hồi"`) & filter chips, offline `Outbox`, `MailDrawerContent`, swipeable `InboxScreen`, Promotions banner row, Extended FAB. |
| `:feature:thread:{api,impl}` | `ThreadDetailScreen` + `ThreadAiCards.kt`: G1 Phishing Banner (heuristic + deep AI), G2 Smart Cards (zero-permission `Intent.ACTION_INSERT` for Calendar, OTP copy, invoice remind), G4 AI Smart Reply Chips (cached in `thread_ai_cache`), G8 Inline Translate Bar (toggle original/VI), G6 `"Nhắc nhẹ"` chip, Reply/All/Forward/Archive/Trash/Star, sandboxed `WebView`. |
| `:feature:compose:{api,impl}` | `ComposeScreen` with Photo/Document Picker, offline Outbox fallback, AI writing helper chips, G3 Pre-send AI Check (instant `missingAttachmentWarning` banner + `"Kiểm tra AI"` dialog). |
| `:feature:assistant:{api,impl}` | `AiTextHelper` (7 Gmail Native AI methods) & `WebSearchSettingsRepository` (`:api`); `GeminiAiLogicProvider` (`channelFlow` idle-timeout fix, `ThinkingLevel.MINIMAL`), `GmailAiJsonParsers`, `ChatCommandsAndSheets.kt` (`ChatSlashCommands`, `SlashAndMentionPopup`, `InChatSearchBar`, `SelectTextBottomSheet`, `PromptLibraryBottomSheet`, `JumpTimelineBottomSheet`, `HandsFreeVoiceStrip`), per-conversation composer drafts, attached thread chip, plain-text copy, `≥ 48.dp` targets, Quote-to-Ask, `< 1/2 >` Regenerate variants, 2-way hands-free voice (`VoiceAndTtsController`), friendly AI error formatter + dismiss. |
| `:feature:settings:{api,impl}` | Redesigned Settings (`SettingsUi.kt`, `SettingsSearchCatalog.kt`, `MailAndRulesSettingsSection.kt`) with 5 collapsed Accordion groups, sticky search, bottom sheets for Templates/Rules/Usage Stats/Memory, and G5 Daily Briefing toggle + morning/evening hours; `AboutScreen`. |

## Entry Points & Core Flows
1. `MainActivity.onCreate()` calls `configureAppCheck(this, intent)` synchronously **before** `setContent` / ViewModels / Firebase calls, and captures `ReminderScheduler.EXTRA_CONVERSATION_ID` from launch/`onNewIntent` to deep-link into `MainTab.CHAT`.
2. `AppRootViewModel` calls `ReminderScheduler.rescheduleAllActive()` on cold startup.
3. `MailAiApp` waits briefly for `AuthRepository.isReady` and always routes directly into `InboxRoute` (`MainWorkspaceShell`) without requiring login on launch. When `activeAccount == null`, `MainWorkspaceShell` defaults to `MainTab.CHAT` under `GUEST_ACCOUNT_ID` (with AI, Web Search, Memory, Todo, and Reminders active, while Gmail tools are hidden/gated and `InboxScreen` shows a Google sign-in card); upon Google OAuth sign-in, guest data atomically transfers to the signed-in account. Tapping the Inbox tab resets folder filter to `ALL_INBOXES` and clears search/detail selection.
4. `RunManager` manages per-conversation turns using in-place `liveMessageId` streaming replacement, `TurnResponseRecovery` continuations (reasoning-only / `MAX_TOKENS` / `length` truncation up to 2 passes with `disableThinking`), `TodoStore` owner-scoped checklists, `RecoveryLedger` duplicate-write protection on resume, and persisted interrupted/paused task states.
5. Approving `reminder_set` requests runtime `POST_NOTIFICATIONS` on Android 13+ before scheduling with `AlarmManager.setAndAllowWhileIdle` (Play-policy compliant without `USE_EXACT_ALARM`).

## GitHub Workflow Lifecycle (Independent of App Version)
- `workflow-manifest.json`: tracks `wf-v1.0.0` separately from app `v1.0.0` / `v1.0.0-beta.1`.
- `.github/workflows/`: `validate.yml`, `ci.yml`, `build-android.yml` (reusable), `release-beta.yml` (`workflow_dispatch`, prerelease), `release-stable.yml` (`workflow_dispatch`, confirmation phrase `RELEASE`, Latest Release).
- Scripts: `scripts/validate_workflows.py`, `scripts/rollback_workflow.sh`, `scripts/write_provenance.py`.

## Current State & Verification Status
- All 18 modules implemented, including `upgrade.md` Clusters 1–4, Settings Accordion redesign, `Flow invariant` streaming fix, and all `upgrade2.md` features (**G1–G8** Gmail Native AI + **C1–C12** Chat upgrades) on Room v7.
- **Unconfirmed (requires real device / GitHub):** Live Gmail OAuth sign-in (`oauth_client` in `app/google-services.json` is empty since only `ai_logic` was provisioned), Room v6→v7 on-device migration, live `MailSyncWorker` Daily Briefing + `AlarmManager` notifications, live `OffscreenPageReader`, hands-free `SpeechRecognizer`/`TextToSpeech` loop on OEM Android devices, Kilo Free Gateway live responses, and GitHub Actions CI/Release execution.
- **No Demo Mode:** Strictly real Google OAuth2 accounts (with local guest AI/Web Search entry before sign-in).
