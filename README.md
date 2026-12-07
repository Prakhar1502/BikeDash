# Bike Dash – handlebar dashboard for Android

A big-button, dark-screen dashboard for riding with your phone on the handlebar.

## Features (v3 cockpit)
- **Cockpit screen** (landscape): speed, gear + RPM arc, lean angle, coolant, throttle, fuel and range, trip strip
- **Google Maps turns on the dashboard**: start navigation in Maps and the next turn, distance and ETA show on Bike Dash
- **🏠 Home**: two-wheeler navigation to your saved address (hold to change)
- **Music bar**: song, artist, album art and ⏮ ⏯ ⏭ for whatever player is running (hold to pick your music app)
- **📞 Favourite** one-tap call (hold to set)
- **Lean angle** from the gyroscope and GPS speed, with max left/right
- **Fuel / range** estimate: tap ⛽ at the pump
- **Opens itself when charging starts** (ignition on), if enabled in ⚙
- Works fully offline; GPS trip keeps counting while you're in Maps or music
- Gear, RPM, coolant and throttle need the Bluetooth OBD adapter (coming next)
- **Demo ride** button shows everything with simulated data

## Download
- Stable: https://github.com/Prakhar1502/BikeDash/releases/download/latest/BikeDash.apk
- Beta (branch builds): https://github.com/Prakhar1502/BikeDash/releases/download/beta/BikeDash.apk

Every build is signed with the same key and gets a higher version number, so a new APK
**installs over the old one** - no uninstalling. (Builds made before v3 used a random key
each time; uninstall one of those once, then install v3.)

## Install on your phone
1. Copy `app-debug.apk` to the phone and tap it.
2. Allow "Install unknown apps" for your file manager/browser when asked.
3. Open **Bike Dash** and allow **Location** (choose *While using the app*) and **Notifications**.
4. Tap ⚙ → **Allow notification access** so music and Google Maps turns show on the dashboard.
5. Allow **Phone** permission on first favourite-call if you want true one-tap calling (otherwise it opens the dialer pre-filled).

## Tips
- Speed needs a clear sky view; the first fix can take 10–30 seconds.
- The phone's battery saver may stop background GPS. If distance stops counting while Maps is open, set Bike Dash's battery usage to *Unrestricted* in app settings.
- Tap the yellow GPS status at the top if GPS is off or permission is missing.
- Never operate the phone while the bike is moving — set your route and music before you ride.
