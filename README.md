# Pairlink

Connects a Samsung Android phone to a Mac over your home Wi-Fi, in the spirit of how an iPhone works with a Mac.

Two small apps:

* **Pairlink for Android** (on the phone)
* **Pairlink for Mac** (a little icon in the menu bar at the top of the screen)

Nothing goes through the internet and there is no account. The two apps talk directly to each other on your Wi-Fi, and everything they send is encrypted with a key made from a pairing code that only your phone and Mac know.

## What it does

| | |
|---|---|
| **Notifications on the Mac** | What shows up on the phone also pops up on the Mac. Apps that allow replying (WhatsApp, Messages, Telegram, and so on) get a **Reply** box right in the Mac notification. There is also a "Dismiss on phone" button, and clearing a notification on the phone clears it on the Mac. |
| **Texts** | A **Messages** window on the Mac shows your text-message conversations and lets you send texts. |
| **Shared clipboard** | Copy text on the Mac and it is ready to paste on the phone. Going the other way takes one tap on the phone (see below). Things copied from password managers are never shared. |
| **Files** | Send files both ways. Mac to phone: menu bar icon, then "Send File to Phone...", or drop a file into the Messages window. Phone to Mac: in any app, tap Share, then **Send to Mac**. Files from the phone land in `Downloads/Pairlink` on the Mac, and files from the Mac land in the phone's `Download/Pairlink` folder. |
| **Links** | Share a web address from the phone with "Send to Mac" and it opens in the Mac's browser. On the Mac, copy a link and choose "Open Copied Link on Phone" to get a tap-to-open notice on the phone. |

## What it does not do (on purpose, or because Android won't allow it)

* **No phone calls** (answering, call audio). You said to leave these out.
* **Texts sent from the Mac may not show up in the phone's Messages app.** Android only lets the default texting app save sent messages. The text is still delivered. It just won't appear in the phone's own thread.
* **"Chat features" (RCS) conversations and apps like WhatsApp are not in the Messages window.** Android does not expose them. They still come through as notifications that you can reply to.
* **Phone to Mac clipboard needs a tap.** Android stops background apps from reading the clipboard, so use the "Send clipboard" button in the Pairlink notification, the "Send my clipboard to the Mac" button in the app, or Share, then Send to Mac.
* **One phone at a time**, and both devices must be on the same Wi-Fi network.
* **Your Galaxy A71 5G is not on Samsung's list for its own AirDrop-style sharing with Macs**, which is why Pairlink has its own file sending.
* **The Mac app is not signed by Apple**, so macOS asks you to approve it the first time (steps below).
* **Not yet tested on real devices.** It was built and checked by software tests only. Expect to report a few rough edges.

## Installing

### On the phone

1. On the phone, open this page and go to **Releases**, then **Pairlink for Android (latest)**, and download `pairlink-android.apk`.
2. Open the downloaded file. Android will ask you to allow installing from this source (Chrome or Files). Allow it, then install.
3. Open **Pairlink**.

### On the Mac

1. On the Mac, go to **Releases**, then **Pairlink for Mac (latest)**, and download `Pairlink-mac.zip`.
2. Double-click the zip, drag **Pairlink** into your **Applications** folder.
3. **First time only:** in Applications, **right-click Pairlink, choose Open**, then click **Open** again. (Double-clicking the first time just shows a warning.)
4. Click **Allow** when it asks to send notifications, and **Allow** if it asks about incoming network connections.
5. A small phone icon appears in the menu bar and your **pairing code** pops up.

## Pairing (once)

1. On the Mac, click the phone icon, then **Show Pairing Code...** (it shows by itself the first time).
2. On the phone, in Pairlink, step **1**: type the code and tap **Save and connect**.
3. Step **2**, **Allow notification access**: switch Pairlink on. If the switch is greyed out and says "Restricted setting", go back, tap **Open App info**, tap the three dots at the top right, choose **Allow restricted settings**, then try again. (Android does this for apps installed outside the Play Store.)
4. Step **3** (only if you want the Messages window): allow texts and contacts.
5. Step **4**: allow Pairlink's notices, and **Let Pairlink run in the background**.
6. On Samsung phones also do this once so it does not get put to sleep: **Settings, Battery, Background usage limits, Never sleeping apps, add Pairlink**.

When it works, the Mac icon changes and the menu says **Connected to** your phone. It reconnects by itself after that, including after a restart of either device.

## If it does not connect

* Both devices must be on the **same Wi-Fi**. Some routers have "client isolation" or a "guest network" setting that stops devices talking to each other. Turn that off, or use the normal network.
* A **VPN** on either device can get in the way. Pause it to test.
* The phone says the pairing code does not match: check it again, or on the Mac choose "Make a New Code..." and type the new one.
* If it keeps failing to find the Mac, type the Mac's address (like `192.168.1.20`, shown in the Mac's Wi-Fi settings) into the optional address box in the phone app.
* Mac firewall: in System Settings, Network, Firewall, make sure Pairlink is allowed incoming connections.

## Privacy and safety

* The pairing code is stored only on your phone and in a private file on your Mac (`~/Library/Application Support/Pairlink`). It is never sent over the network.
* Treat the code like a Wi-Fi password. Anyone who has it and is on your Wi-Fi could connect as your phone.
* The Mac announces its name on your home network so the phone can find it. That is visible to other devices on the same Wi-Fi.
* Notification contents are visible on the Mac while connected, including private messages. Switch off "Show my phone's notifications on the Mac" in the phone app any time.

## For developers

`PROTOCOL.md` explains the connection and message format. The phone app is Kotlin (no extra libraries beyond OkHttp). The Mac app is Swift (SwiftUI and Network framework). GitHub builds both automatically. To check the Mac app's encryption against the phone's: `swift run Pairlink --selftest` from the `mac` folder.
