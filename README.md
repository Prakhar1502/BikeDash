# Bike Dash – handlebar dashboard for Android

A big-button, dark-screen dashboard for riding with your phone on the handlebar.

## Features
- **Live speed** (km/h) from GPS, in huge text
- **Trip stats**: distance (km), ride time, average and max speed
  - Timer starts when you first move; jitter at signals is ignored
  - Keeps counting while you're in Google Maps, music, or on a call (runs as a foreground service with a notification)
- **Pause / Reset / End ride**
- **🗺️ Maps** – opens Google Maps
- **🏠 Go Home** – starts Google Maps turn-by-turn in **two-wheeler mode** to your saved address (long-press to change it)
- **🎵 Music** – opens YouTube Music / Spotify / JioSaavn / Wynk / Gaana (long-press to pick any app) plus **⏮ ⏯ ⏭** controls that work with whatever is playing
- **📞 Dialer**, **👥 Contacts**, **⭐ Favourite** one-tap call (long-press to set, or pick from contacts)
- Clock, battery %, GPS accuracy; screen stays on while open

Requires Android 7.0 or newer.

---

## Get the APK – Option A: GitHub (no software to install)
1. Create a new repository on GitHub (it can be private).
2. Upload **everything inside this folder** (including the hidden `.github` folder). Easiest way: on the repo page choose *Add file → Upload files* and drag the folder contents in; or use `git push`.
3. Open the **Actions** tab. The **Build APK** workflow runs automatically (or click *Run workflow*). It takes about 3–5 minutes.
4. Open the finished run → under **Artifacts** download **BikeDash-apk** → unzip → `app-debug.apk`.

## Get the APK – Option B: Android Studio
1. Install Android Studio, then *File → Open* this folder.
2. Let Gradle sync (accept any SDK/wrapper prompts).
3. *Build → Build App Bundle(s)/APK(s) → Build APK(s)*.
   Output: `app/build/outputs/apk/debug/app-debug.apk`.

## Install on your phone
1. Copy `app-debug.apk` to the phone and tap it.
2. Allow "Install unknown apps" for your file manager/browser when asked.
3. Open **Bike Dash** and allow **Location** (choose *While using the app*) and **Notifications**.
4. Allow **Phone** permission on first favourite-call if you want true one-tap calling (otherwise it opens the dialer pre-filled).

## Tips
- Speed needs a clear sky view; the first fix can take 10–30 seconds.
- The phone's battery saver may stop background GPS. If distance stops counting while Maps is open, set Bike Dash's battery usage to *Unrestricted* in app settings.
- Tap the yellow GPS status at the top if GPS is off or permission is missing.
- Never operate the phone while the bike is moving — set your route and music before you ride.
