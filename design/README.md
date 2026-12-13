# KodaHosting mobile design

Open [mobile.html](mobile.html) locally from a checkout or an extracted source ZIP. No Android build, account, API keys or web server are needed. The page uses the fonts and launcher icon in the repository. Open the file in a browser after downloading the source, since GitHub displays the HTML as code.

Use **Screen** to switch between the server list, More sheet, dashboard and empty state. Change **Theme** and **Connection** to check light and dark mode or offline actions. Tap a server name for its dashboard. Start and Stop only change the sample data in memory. Other destinations are placeholders. Reload to reset.

For a design contribution, edit the HTML and CSS or share a mockup. A static design is enough. Include a narrow phone, light and dark mode, and what happens when the user loses internet access. Leave signing, production data and network integration out of the design.

## Home and server controls

| Area | Visible actions and states |
| --- | --- |
| Header | Server count, notifications and unread badge, settings, **…** |
| More sheet | Support, debug log, new database, Discord, GitHub, donate |
| Server list | Server icon and name, address, status badge, software, players or version, uptime, TPS, memory, Start or Stop. An archived server can offer Wake up. |
| Creation | New server floats above the list. New database is dimmed in More and explains why creation is disabled when tapped. |
| Dashboard | Server status, players, memory, connection, start, stop and restart. Additional tabs cover console, files, plugins or mods, and settings. |

The default Android layout uses square, full-width rows, one status badge per server, 10 dp button corners and Koda orange for the primary action. Keep selected tabs, focus and errors distinguishable. Use spacing and background color to group ordinary controls.

The Android layouts live in [activity_main.xml](../app/src/main/res/layout/activity_main.xml), [item_server_legacy.xml](../app/src/main/res/layout/item_server_legacy.xml) and [view_server_dashboard.xml](../app/src/main/res/layout/view_server_dashboard.xml). [HomeActions.java](../app/src/main/java/eu/kodanetwork/mchost/ui/HomeActions.java) builds the More sheet. The HTML is a design sketch. The Android layouts and tests show the actual components.

## Preview a block on Android

1. Open **Settings**. Tap the **version number** on the app info card ten times in quick succession, keeping each gap under half a second. If Developer options is already visible, skip this step.
2. Open **Developer options → Preview startup and blocks**. Tap a check or a notice. Scroll to see all 19 choices.
3. Dismiss the sample with its button or Back. The choices stay open so you can compare another state. Close the list to return to Settings.

The preview uses temporary UI state. Retry and Continue dismiss the sample. Full screens inflate their layouts with no account, appeal, update or server actions attached. Opening a preview never runs the selected protection, changes a verdict or submits a request. No real suspension or device modification is needed. The separate 60-second region simulator is unnecessary for this.

### All seven cold-start checks

| Choice | What is checked | What happens when unavailable |
| --- | --- | --- |
| Checking internet access | Android reports a validated connection | Local startup continues. Account, cloud and VPS work waits for a connection. The home sheet offers **Continue offline**. |
| Checking device security | Completion of the local device check | Retry. A completed check is separate from any access restriction. |
| Verifying account access | The backend returns an account access decision | Retry if the response is missing while online. An actual suspension opens its own screen. |
| Checking service availability | Cloud settings for maintenance, terms and app version | Retry if the request fails. An active maintenance period has a separate screen. |
| Preparing local databases | Bundled MariaDB and Redis setup | Continue or retry. A server that needs the missing component may fail to start. |
| Connecting to the hosting service | Android binds the local server service | Retry. Local controls need this service even offline. |
| Checking the VPS tunnel | Recent VPS telemetry, normally no more than three minutes old | Continue or retry. A stale reading cannot confirm public access. |

The **18-second timeout** applies to an unfinished startup attempt. It offers Retry, including when a normally optional check never completes. The timeout preview uses a pending hosting service as its example. Google Play Integrity is absent from the startup checks, including for GitHub installs.

The other **11 choices** cover disabled database creation, account suspension, region availability, device suspension, debugging warning, security warning, maintenance, infrastructure overload, legal agreements, the app update prompt and the server version change warning. Some sample text comes from the default layout. These notices are separate from the seven cold-start checks.

### Try an actual connection change

On an already configured phone, turn off both mobile data and Wi-Fi, then open the app. Choose **Continue offline**. Start an installed server with its runtime and required files already present. On the same phone, use `localhost:<port>`, substituting the server port. Restore Wi-Fi or mobile data and wait for Android to validate it. The app listens for network changes and rechecks every 2.5 seconds while observed. The server's saved public address stays intact.

| Available locally | Dimmed or blocked until internet returns |
| --- | --- |
| Existing installed servers, local start and stop, console, files and local exports | Public tunnels, wake or hibernate, transfers, DNS, invites, new servers, runtime downloads, updates, remote deletion |
| Settings, appearance, debug log and previews | Notifications, support, tickets, chat, attachments, external links, account and Minecraft linking, device management, data requests, account recovery and online verification |
| Local server information and connection address | Plugins and mods, extension store, AI help, online add-ons, resource pack upload and remote dashboard features |

A disabled database creator stays disabled when internet returns. A server shown as **Online** can still be running locally while the phone is offline. See [OnlineFeatures.java](../app/src/main/java/eu/kodanetwork/mchost/ui/OnlineFeatures.java) for the controls on each screen.

## Run the Android tests

Use JDK 21 and the Android SDK from the [build instructions](../README.md#building-from-source). Run the following from the repository root. The first run downloads Gradle and test dependencies. The layout tests use Robolectric with Android API 35 and a plain test application. No device or live account is required.

```sh
# Default JVM suite
bash gradlew :app:testDebugUnitTest

# All JVM and Android layout tests, including the block previews
bash gradlew -PuiChecks :app:testDebugUnitTest

# Only the preview menu or an individual startup failure
bash gradlew -PuiChecks :app:testDebugUnitTest --tests '*BlockLayoutTest'
bash gradlew -PuiChecks :app:testDebugUnitTest --tests '*BootLayoutTest.databaseUnavailable'
```

Open `app/build/reports/tests/testDebugUnitTest/index.html` for results. The screen tests save PNGs under `app/build/reports/screens/testDebugUnitTest/`. Rendered fixtures use sample data. They check layout and UI behavior without testing real network services or the result of a live security decision.

## Android test inventory

The default suite has 45 tests. The `uiChecks` option adds 51, bringing the total to 96. Each entry below is a JUnit method that can be selected with `--tests '*ClassName.methodName'`.

### Startup, offline behavior and screen layouts

**[BootStateTest](../app/src/test/java/eu/kodanetwork/mchost/ui/BootStateTest.java)** · 9 tests

Startup decisions, offline transitions and required checks

- `anyLastCheckHoldsTheScreen`
- `deadlineIsNotAValidVerdict`
- `githubInstallCanFinishStartupWithoutPlayIntegrity`
- `losingInternetDoesNotSkipLocalRequirements`
- `missingTelemetryIsReported`
- `networkLossDefersPendingOrFailedRemoteChecksOnly`
- `offlineLocalDatabaseFailureStillWarns`
- `offlineWaitsOnlyForLocalChecks`
- `requiredFailuresCannotBeAcknowledgedAsSuccess`

**[BootLayoutTest](../app/src/uiTest/java/eu/kodanetwork/mchost/ui/BootLayoutTest.java)** · 15 tests

Individual failures, timing, retries, splash bounds and motion

- `accountUnavailable`
- `cloudUnavailable`
- `databaseUnavailable`
- `deviceUnavailable`
- `logoBoundsAndLaunchFrame`
- `motionAndReveal`
- `networkLossBeforeCompletion`
- `optionalFailureRequiresAnExplicitChoice`
- `pausedAndDestroyed`
- `reconnectDuringStartup`
- `responsive`
- `serviceUnavailable`
- `startsOffline`
- `timeoutAndLateResult`
- `vpsUnavailable`

**[BlockLayoutTest](../app/src/uiTest/java/eu/kodanetwork/mchost/ui/BlockLayoutTest.java)** · 2 tests

All 19 preview choices in both settings layouts

- `previewClassic`
- `previewMaterial`

**[InternetLayoutTest](../app/src/uiTest/java/eu/kodanetwork/mchost/ui/InternetLayoutTest.java)** · 11 tests

Connection changes, offline controls, local addresses and ticket drafts

- `detailControlsAndTabs`
- `localhostAddressDoesNotMutatePublicHost`
- `moreMenuTracksConnectionWhileOpen`
- `offlineHome`
- `offlineM3`
- `offlineSettings`
- `offlineSleek`
- `offlineWebsite`
- `pollAndStop`
- `unsentTicketSurvivesDisconnect`
- `validatedNotJustWifi`

**[MainLayoutTest](../app/src/uiTest/java/eu/kodanetwork/mchost/ui/MainLayoutTest.java)** · 5 tests

Default home, More, database notice, settings, server tabs and creation forms

- `dark`
- `german`
- `light`
- `pl`
- `zh`

**[LayoutTest](../app/src/uiTest/java/eu/kodanetwork/mchost/ui/LayoutTest.java)** · 18 tests

Alternative layouts, screen sizes, languages and developer preferences

- `chinese`
- `classic`
- `comparison`
- `database`
- `developerSettingsLayouts`
- `german`
- `homeScreens`
- `large`
- `live`
- `offlineDark`
- `phoneDark`
- `phoneLight`
- `polish`
- `preferenceScope`
- `smallHome`
- `tabsDark`
- `tabsLight`
- `tabsSmall`

### Extensions

**[ExtensionExamplesTest](../app/src/test/java/eu/kodanetwork/mchost/extension/ExtensionExamplesTest.java)** · 1 test

Bundled examples

- `exampleManifestsInstallOnThisBuild`

**[ExtensionInstallerTest](../app/src/test/java/eu/kodanetwork/mchost/extension/ExtensionInstallerTest.java)** · 6 tests

Packaging, paths and checksum

- `computesSha256`
- `installsFlatPackage`
- `installsPackageWithWrapperFolder`
- `rejectsAbsolutePathsAndDriveLetters`
- `rejectsMissingManifest`
- `rejectsPathTraversalInEntries`

**[ExtensionManifestTest](../app/src/test/java/eu/kodanetwork/mchost/extension/ExtensionManifestTest.java)** · 25 tests

Manifest schema, permissions, theme and contributions

- `acceptsAutomationsFile`
- `defaultsUiTitleToName`
- `normalizesPermissions`
- `parsesContributions`
- `parsesFullThemeAndServerTabs`
- `parsesSettingsEntries`
- `parsesValidManifest`
- `rejectsAutomationsWithoutJsonSuffix`
- `rejectsBadContributions`
- `rejectsBadServerTabs`
- `rejectsBadSettingsEntries`
- `rejectsBadThemeColors`
- `rejectsBrokenJson`
- `rejectsDuplicatePacks`
- `rejectsInvalidHttpPermission`
- `rejectsInvalidId`
- `rejectsInvalidVersionAndVersionCode`
- `rejectsMissingLicense`
- `rejectsNewerMinAppVersion`
- `rejectsPathTraversal`
- `rejectsTooManyConsoleChips`
- `rejectsTooManyServerTabs`
- `rejectsUnknownPermission`
- `rejectsUnsupportedSchema`
- `withoutContributionsNothingIsDeclared`

**[ExtensionShimTest](../app/src/test/java/eu/kodanetwork/mchost/extension/ExtensionShimTest.java)** · 4 tests

WebView shim insertion and transports

- `fallsBackToPrefix`
- `injectsAfterDoctypeWhenHeadIsMissing`
- `injectsAfterHead`
- `supportsBothTransports`
