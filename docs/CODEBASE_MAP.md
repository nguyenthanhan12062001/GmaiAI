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
| `:app` | Entry point (`MailAiApplication`, `AppCheckInitializer`, `MainActivity`, `MailAiApp`), `POST_NOTIFICATIONS` + `ReminderReceiver` manifest registration, cold/warm reminder notification deep-link routing (`extra_conversation_id`), adaptive `NavigationBar`/`NavigationRail` + List-Detail shell, contextual Drawers, Hilt root. |
| `:core:common` | Pure Kotlin: `AppDispatchers`, sealed `AppError`, `GUEST_ACCOUNT_ID`/`isGuestAccountId`, `runCatchingCancellable`, `isAuthError`, `safeId`, `SecretRedactor` (redacts OAuth/Gemini/Search API keys & tokens), `EmailTextSanitizer`, `formatMailTimestamp`. |
| `:core:model` | Pure Kotlin immutable models: `MailModels.kt` & `AiModels.kt` (`ChatConversation`, `ChatMessage` with `chatHistoryMatches`/`memoryReceipts`/`webSources`, `AiMemoryItem`, `TodoItem`/`TodoStatus`, `ReminderItem`, `SearchDepth`, `WebSourceReceipt`, `SearchKeyEntry`/`SearchKeyPool`, `WebSearchProviderInfo`, `SearchKeyCheckResult`, `AppPreferences.searchDepth`/`disabledSearchProviders`). |
| `:core:designsystem` | Dark-first M3 theme (`MailAiTheme.kt`, bundled Plus Jakarta Sans / Inter / JetBrains Mono `.ttf`), `SharedChrome.kt` (`MailAiTopPillBar`, `AccountAvatar`, `SenderAvatar`, `MintBadge`, `MailAiDrawerPillItem`, `MailAiBottomBar`, `MailAiNavRail`, `EmptyStateView`). |
| `:core:database` | Room v3 (`MailAiDatabase` with `MIGRATION_1_2` & `MIGRATION_2_3`, `AccountDao.upsertAndMigrateGuestData` atomic guest->account transfer, `ReminderEntity`/`ReminderDao`, extended `ai_memories`, `chat_conversations`, `chat_messages.webSourcesJson`), `UserPreferencesDataSource` (`SHOW_TODO_PILL`, `SEARCH_DEPTH`, `DISABLED_SEARCH_PROVIDERS`), `WebSearchKeyStore` (`DataStore` per-provider key pools), `DatabaseModule`. |
| `:core:network` | `GmailApiService` (Retrofit v1 + `AccountTokenProvider`), `GmailMimeCodec`, `NetworkResilience` (`RetryPolicy`, `ApiException`, `HarnessFreeLimit`, `SseStreamReader`, `parseOpenAiChunkError`), `NetworkModule` (`HttpLoggingInterceptor.Level.NONE`, standard + `@Named("sse")` OkHttpClient). |
| `:feature:auth:{api,impl}` | Multi-account OAuth2 via `Identity.getAuthorizationClient` (`openid`, `email`, `profile`, `gmail.modify`), `AuthRepository.isReady` initial load signal, automatic migration of `GUEST_ACCOUNT_ID` conversations/messages/memories/reminders on sign-in, `SignInScreen`, `AccountSwitcherDialog`. |
| `:feature:inbox:{api,impl}` | Account-scoped Gmail cache, labels, search, modify, trash/untrash, offline `Outbox`, `MailDrawerContent`, swipeable `InboxScreen` (with Google sign-in CTA card when no account is linked), Promotions banner row, Extended FAB. |
| `:feature:thread:{api,impl}` | `ThreadDetailScreen`, Reply/All/Forward/Archive/Trash/Star, Room-cached AI summary, `"Hỏi AI về thư này"`, sandboxed `WebView` (JS disabled, CSP enforced). |
| `:feature:compose:{api,impl}` | `ComposeScreen` with Photo/Document Picker, offline Outbox fallback, AI writing helper chips. |
| `:feature:assistant:{api,impl}` | `WebSearchSettingsRepository` (`:api`); `GeminiAiLogicProvider` & `KiloFreeProvider`, `CompatHistory.normalize()`, `LlmHistoryCompactor`, `MemoryPolicy`, `TodoStore`/`TodoParser`/`TodoPrompt` + `FloatingTaskDock`, `RunRecovery`/`RecoveryLedger` + `TaskProgressCard`, `MessageQueueCard`, `ChatHistoryMatchesRow`, `ChatMemoryReceiptsRow`, `WebSourcesRow`, `AssistantExtraTools`, `ReminderScheduler` + `ReminderReceiver`, `InlineDraftComposerCard`, and Web Search/Reader engine (`WebHttpSecurity`, `WebContentExtract`, `SearchProvidersAndCache`, `SearchKeylessAndApis`, `SearchOtherApis`, `SearchPassages`, `OffscreenPageReader` with `VirtualDisplay` + `Presentation`, `WebTools` providing `web_search`/`web_fetch`/`browser_read`). |
| `:feature:settings:{api,impl}` | `SettingsScreen` + `WebSearchSettingsCard` (`WebSearchSection.kt`: `SearchDepth` chips, keyless toggle, 11 search API providers, multi-key pool dialog with live `testKey`) + `MemorySettingsCard` (`MemorySection.kt`), `AboutScreen`. |

## Entry Points & Core Flows
1. `MainActivity.onCreate()` calls `configureAppCheck(this, intent)` synchronously **before** `setContent` / ViewModels / Firebase calls, and captures `ReminderScheduler.EXTRA_CONVERSATION_ID` from launch/`onNewIntent` to deep-link into `MainTab.CHAT`.
2. `AppRootViewModel` calls `ReminderScheduler.rescheduleAllActive()` on cold startup.
3. `MailAiApp` waits briefly for `AuthRepository.isReady` and always routes directly into `InboxRoute` (`MainWorkspaceShell`) without requiring login on launch. When `activeAccount == null`, `MainWorkspaceShell` defaults to `MainTab.CHAT` under `GUEST_ACCOUNT_ID` (with AI, Web Search, Memory, Todo, and Reminders active, while Gmail tools are hidden/gated and `InboxScreen` shows a Google sign-in card); upon Google OAuth sign-in, guest data atomically transfers to the signed-in account. Tapping the Inbox tab resets folder filter to `ALL_INBOXES` and clears search/detail selection.
4. `RunManager` manages per-conversation turns using in-place `liveMessageId` streaming replacement, single-pass `answerNudge`, `TodoStore` owner-scoped checklists, `RecoveryLedger` duplicate-write protection on resume, and persisted interrupted/paused task states.
5. Approving `reminder_set` requests runtime `POST_NOTIFICATIONS` on Android 13+ before scheduling with `AlarmManager.setAndAllowWhileIdle` (Play-policy compliant without `USE_EXACT_ALARM`).

## GitHub Workflow Lifecycle (Independent of App Version)
- `workflow-manifest.json`: tracks `wf-v1.0.0` separately from app `v1.0.0` / `v1.0.0-beta.1`.
- `.github/workflows/`: `validate.yml`, `ci.yml`, `build-android.yml` (reusable), `release-beta.yml` (`workflow_dispatch`, prerelease), `release-stable.yml` (`workflow_dispatch`, confirmation phrase `RELEASE`, Latest Release).
- Scripts: `scripts/validate_workflows.py`, `scripts/rollback_workflow.sh`, `scripts/write_provenance.py`.

## Current State & Verification Status
- All 18 modules implemented, including all 4 upgrade clusters plus login-optional guest entry & automatic guest-to-account data migration on Google OAuth sign-in.
- **Unconfirmed (requires real device / GitHub):** Live Gmail OAuth sign-in and end-to-end guest->account Room migration on device, live `AlarmManager` + notification firing across device Doze/reboot, live `OffscreenPageReader` (`VirtualDisplay` + `Presentation`) WebView extraction on target OEM Android devices against JS-walled sites, Kilo Free Gateway live responses, GitHub Actions CI/Release execution with the 4 GitHub Secrets, and 40-char SHA pinning of external GitHub Actions.
- **No Demo Mode:** Strictly real Google OAuth2 accounts (with local guest AI/Web Search entry before sign-in).
