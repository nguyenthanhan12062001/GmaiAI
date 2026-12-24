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
| `:core:model` | Pure Kotlin immutable models: `MailModels.kt` (`MailMessage` incl. `replyToEmail`, `unsubscribeUrl`/`Mailto`/`OneClick`) & `AiModels.kt` (`ChatConversation`, `ChatMessage`, `AiMemoryItem`, `TodoItem`/`TodoStatus`, `ReminderItem`, `UsageEventRecord`, `SearchDepth`, `AppPreferences.searchDepth`/`disabledSearchProviders`/`deferTools`/`autoCompactTokens`). |
| `:core:designsystem` | Dark-first M3 theme (`MailAiTheme.kt`, bundled Plus Jakarta Sans / Inter / JetBrains Mono `.ttf`), `SharedChrome.kt` (`MailAiTopPillBar`, `AccountAvatar`, `SenderAvatar`, `MintBadge`, `MailAiDrawerPillItem`, `MailAiBottomBar`, `MailAiNavRail`, `EmptyStateView`). |
| `:core:database` | Room v6 (`MailAiDatabase` up to `usage_events`, `AccountDao.upsertAndMigrateGuestData`, `ReminderEntity`/`ReminderDao`, `EmailTemplateDao`, `LocalRuleDao`, `UsageEventDao`), `UserPreferencesDataSource` (`SHOW_TODO_PILL`, `SEARCH_DEPTH`, `DISABLED_SEARCH_PROVIDERS`, `DEFER_TOOLS`, `AUTO_COMPACT_TOKENS`), `WebSearchKeyStore`, `DatabaseModule`. |
| `:core:network` | `GmailApiService` (Retrofit v1 + `AccountTokenProvider`), `GmailMimeCodec` (parses `From`, `Reply-To`, `List-Unsubscribe`), `NetworkResilience` (`RetryPolicy`, `ApiException`, `HarnessFreeLimit`, `SseStreamReader`, `parseOpenAiChunkError`), `NetworkModule`. |
| `:feature:auth:{api,impl}` | Multi-account OAuth2 via `Identity.getAuthorizationClient` (`openid`, `email`, `profile`, `gmail.modify`), `AuthRepository.isReady` initial load signal, automatic migration of `GUEST_ACCOUNT_ID` conversations/messages/memories/reminders on sign-in, `SignInScreen`, `AccountSwitcherDialog`. |
| `:feature:inbox:{api,impl}` | Account-scoped Gmail cache, labels, search, modify, trash/untrash, offline `Outbox`, `MailDrawerContent`, swipeable `InboxScreen` (with Google sign-in CTA card when no account is linked), Promotions banner row, Extended FAB. |
| `:feature:thread:{api,impl}` | `ThreadDetailScreen`, Reply/All/Forward/Archive/Trash/Star, Room-cached AI summary, `"Hỏi AI về thư này"`, sandboxed `WebView` (JS disabled, CSP enforced). |
| `:feature:compose:{api,impl}` | `ComposeScreen` with Photo/Document Picker, offline Outbox fallback, AI writing helper chips. |
| `:feature:assistant:{api,impl}` | `WebSearchSettingsRepository` (`:api`); `GeminiAiLogicProvider` (`ThinkingLevel.MINIMAL` when `disableThinking = true`, chunk-idle/thinking-only watchdog), `CompatHistory.normalize()`, `LlmHistoryCompactor`, `MemoryPolicy` (`budgetFor`, `selectWithOverflow`, `matchedIdsForQuery`), `DeferredTools` + `ToolSearchTool`, `ContextBreakdown` (`ContextWindowRingButton`), `ContextOverflow` (`estimateScale`), `ToolOutputPruner` (head+tail), `AttachmentTextExtractor` (bounded DOCX/XLSX/PDF UTF-16BE), `MailSafetyGuards` + `MailQuickWorkflows`, `ToolExecutor` (incl. `template_list`, `template_save`, `rule_suggest`, `unsubscribe_candidates`), `TodoStore`/`FloatingTaskDock`, `RunRecovery`/`RecoveryLedger`, `ReminderScheduler`, `InlineDraftComposerCard`, Web Search/Reader engine (`WebTools`). |
| `:feature:settings:{api,impl}` | `SettingsScreen` + `WebSearchSettingsCard` (`WebSearchSection.kt`), `MemorySettingsCard` (`MemorySection.kt`), `MailAndRulesSettingsSection` (`deferTools`, `autoCompactTokens`, templates, local rules), `AboutScreen`. |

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
- All 18 modules implemented, including all 4 upgrade clusters plus login-optional guest entry & automatic guest-to-account data migration on Google OAuth sign-in.
- **Unconfirmed (requires real device / GitHub):** Live Gmail OAuth sign-in and end-to-end guest->account Room migration on device, live `AlarmManager` + notification firing across device Doze/reboot, live `OffscreenPageReader` (`VirtualDisplay` + `Presentation`) WebView extraction on target OEM Android devices against JS-walled sites, Kilo Free Gateway live responses, GitHub Actions CI/Release execution with the 4 GitHub Secrets, and 40-char SHA pinning of external GitHub Actions.
- **No Demo Mode:** Strictly real Google OAuth2 accounts (with local guest AI/Web Search entry before sign-in).
