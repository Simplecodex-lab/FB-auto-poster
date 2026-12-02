# Facebook Page Daily Video & Reels Auto-Poster

Native Android app built with Kotlin, Jetpack Compose, Material 3, Room, WorkManager, OkHttp, and AndroidX Security Crypto. It queues videos locally and sends them directly to a Facebook Page through the Meta Graph API (v21.0); it does not create Facebook drafts.

## Features

- Pick phone videos with Android's Storage Access Framework and retain read access to each selected URI.
- Per-item Reel or Standard Video choice, title/caption fields, reorder, Post Now, retry failed items, and delete.
- Standard video upload streams from `ContentResolver` to the Graph Video API; Reel publishing uses the start/upload/finish flow and streams the selected URI without loading the full video into memory.
- Room-backed queue, settings, and attempt history; Page token protected with `EncryptedSharedPreferences`.
- One daily scheduled queue item with a local `YYYY-MM-DD@HH:MM` slot key and WorkManager network constraint. Upload workers use a foreground notification while active.
- Dry Run starts enabled. It records a simulated attempt without calling Facebook and removes the processed item from the queue, allowing the schedule/queue flow to be tested safely.

## Build locally

Requirements: Android Studio with Android SDK Platform 35 and Build Tools 35.0.0, and JDK 17.

```sh
cd FacebookPageAutoPoster
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. For a local release variant:

```sh
./gradlew assembleRelease
```

The release APK is **unsigned** by default. Sign it with your own release keystore before distribution; never commit signing credentials. Android Studio can also open this folder and build/run the `app` configuration.

On Windows, use Android Studio's Gradle build action or install Gradle 8.9 and run `gradle assembleDebug` from this directory.

## GitHub Actions APK build

The included `.github/workflows/build-apk.yml` builds debug and release variants on pushes/PRs to `main` or `master`, and on manual `workflow_dispatch` runs. In GitHub, open **Actions → Build Android APK → Run workflow** for a manual build. Download `facebook-page-auto-poster-apks` from the completed run's Artifacts section. Debug APK is installable for testing; release APK is unsigned unless you add a signing step backed by repository secrets.

## First launch and Meta setup

1. Install the debug APK and leave **Dry Run** enabled initially.
2. In Meta for Developers, create/select an app and configure the relevant Facebook Login / Pages API products. Obtain the Page ID and a Page Access Token with the permissions and review approvals Meta currently requires for publishing (commonly `pages_show_list`, `pages_read_engagement`, and `pages_manage_posts`). App Review/business verification may be needed for Pages and users outside app roles.
3. Enter the Page ID and token under **Schedule & FB**, tap **Verify FB Page**, and save settings. The token is stored encrypted on-device; app backup is disabled.
4. Add a video, select its post type and edit the caption. Keep Dry Run on to exercise queue behavior. Turn Dry Run off only after confirming the Page and permissions.
5. Enable auto-scheduling, choose a daily time, then save. The first queued item is attempted at the next selected local-time slot. Successful or dry-run attempts consume that item; failed uploads stay queued for manual retry.
6. For more reliable background operation, use the in-app battery settings button and set battery use to **Unrestricted** / disable optimization. Grant notification permission if Android prompts. On some OEMs, background tasks can still be delayed or stopped.

## Important runtime notes

- Android WorkManager is durable and network-constrained, but it is not an exact-alarm service: Android may run work later than the selected minute due to Doze, battery policy, connectivity, or vendor restrictions. The app schedules one queue item per daily slot, not multiple items at one slot.
- Meta can change API versions, permissions, limits, and publishing requirements. This project uses the explicitly requested `v21.0`; confirm that version is still available to your Meta app before production deployment. A Page access token can expire or be revoked.
- Reel API availability and eligibility vary by Page/account and Meta policy. A successful response is logged with the returned video ID; errors from Graph API are logged for troubleshooting.
- The currently selected URI must remain readable. If the source is removed or access is revoked, re-add the video.
- No third-party token is sent anywhere except Meta's Graph API endpoints. Use a dedicated Page token and protect the unlocked device.
