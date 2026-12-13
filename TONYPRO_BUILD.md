# TonyPro TG Viewer v0.5

Android TV, Android 8+. ARM32 and ARM64 test APKs.

Each user registers their own API ID and API Hash at https://my.telegram.org/apps and enters them once on their television. The credentials are stored in the application's private local preferences. QR authorization connects the user's own Telegram session. No shared developer API keys are read or embedded by the build. Do not send API hashes, login codes or passwords to the repository or to the developer.

Run the TonyPro TG Viewer v0.5 workflow manually, or update its definition to trigger a build. No scheduled builds. The application ID is com.tonypro.tgviewer. Android treats this as a separate application from v0.3; reauthentication is required. Debug signing can differ between runners.
