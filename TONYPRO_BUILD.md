# TonyPro TG Viewer v0.3

Android TV, Android 8+. ARM32 and ARM64 test APKs.

For direct QR login, register an application at https://my.telegram.org/apps and set repository Actions secrets `TELEGRAM_API_ID` and `TELEGRAM_API_HASH`. No credentials should be committed to this repository. The build will embed them in the client (not resistant to reverse engineering). Without valid values the test APK presents a one-time manual API configuration fallback. Telegram user login codes and passwords are never needed in GitHub.

Run the `TonyPro TG Viewer v0.3` workflow manually after setting the secrets. The workflow also runs when its definition changes; no schedule. Existing application ID is kept for compatibility; debug signing can differ between runners.
