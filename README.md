<div align="center">

# F.R.I.D.A.Y. (Android)
### *A personal assistant that lives on your phone and speaks Hinglish*

[![Kotlin](https://img.shields.io/badge/Kotlin-1.9.24-7F52FF.svg?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Platform-Android_8.0+_(API_26+)-3DDC84.svg?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Target SDK](https://img.shields.io/badge/Target_SDK-34-brightgreen.svg?style=for-the-badge&logo=android)](https://developer.android.com)
[![Gemini AI](https://img.shields.io/badge/Brain-Google_Gemini-4285F4.svg?style=for-the-badge&logo=google&logoColor=white)](https://ai.google.dev/)
[![Sherpa ONNX](https://img.shields.io/badge/Hotword-Sherpa--ONNX_Zipformer-FF6F00.svg?style=for-the-badge)](https://github.com/k2-fsa/sherpa-onnx)
[![License](https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge)](LICENSE)

> **"Always at your service, Sir."**

Say "Friday" and she calls, replies, reminds, locks distracting apps and tells you what you missed.
A small ball of fire floats over your apps. It smoulders when idle and flares up when she listens or speaks.

</div>

---

## Key highlights

### 1. On-device wake word
"Friday" is spotted offline by Sherpa-ONNX (Zipformer). No audio leaves the phone before you say it.

### 2. E.D.I.T.H. and screen vision
- Ask "ye kya hai" and Gemini looks at your screen and answers.
- Edith watches along and comments, and skips banking, chat, mail and password screens.
- The reel guard counts reels and speaks up at ten.

### 3. Messages
- An update when you unlock: who wrote, which calls you missed. VIPs are announced at once.
- **"Rahul ko bol do 10 minute me aa raha hoon"** sends a WhatsApp after you confirm it. WhatsApp Business works too.
- **"Rahul se tum baat kar lo"** lets Friday chat for you. She says she is an AI assistant first, stops after 30 minutes or 10 replies, and leaves money, codes and emergencies to you.
- Spots plans such as "kal 5 baje milte hain" and offers to remind you.

### 4. Calls
- **"Papa ko call lagao"** matches whole names, asks when two people fit, and gives you a moment to cancel.
- **"Call back karo"** rings the last person you missed.
- **"Tum baat kar lo"** while it rings rejects the call and continues with the caller on WhatsApp.

### 5. Focus, detox and college
- **"2 ghante padhna hai"** shuts distracting apps and silences notifications. Calls and VIPs still get through.
- **"YouTube pe 20 minute ka detox lagao"** sets a daily limit for any app.
- Your timetable, typed or read from a photo: a reminder before each lecture, vibrate during it.

### 6. Your day
- A morning briefing with weather, calendar, lectures and tasks.
- A night recap with screen time, reels, spending, open tasks and tomorrow.
- **"Is hafte kitna kharcha hua"** adds up bank SMS on the phone.
- **"Yaad rakhna ki…"**, **"5 baje call karna hai yaad dilana"**, meal reminders, alarms and timers.

### 7. Home screen widget
Weather from Open-Meteo with an hourly temperature curve, and a mic button.

---

## Privacy

| Stays on the phone | Goes to Gemini |
|---|---|
| Wake word audio | Your questions, with your "About you" text and saved notes |
| Unlock updates, VIP alerts and plan spotting | Screenshots, when you ask about the screen or Edith is on |
| Night recap and morning briefing | Unread notifications, when you ask what you missed |
| Bank SMS and spending totals | Messages in a chat you asked Friday to handle |
| Notes, VIPs and API key, encrypted with the Android Keystore | A timetable photo, when you pick one |

Codes and bank alerts are left out of notification summaries. Banking, UPI and password screens are refused even when you ask.
There are no ads, trackers or analytics.

---

## Getting started

You need JDK 17, an `arm64-v8a` phone with Android 8.0 or newer, and a [Gemini API key](https://aistudio.google.com/).

1. Clone the repository:
   ```bash
   git clone https://github.com/ius-sharma/Friday-Andriod.git
   ```
2. Connect the phone with USB debugging on and run the app from Android Studio. On Windows you can also double-click `update-phone.bat`; check the `adb` path at the top first.
3. Open **Settings** in Friday, paste the key and allow the permissions you want to use.

Run the unit tests with `gradlew testDebugUnitTest`, or double-click `run-tests.bat`.

### Permissions

Each one powers a feature. Skip any you do not need.

| Permission | Used for |
|---|---|
| Show over other apps | The bubble, messages and card |
| Microphone | Wake word and voice commands |
| Screen capture | Questions about the screen, Edith |
| Accessibility | Typing, pressing send, locking apps, counting reels |
| Read notifications | Message updates, replies, silence in focus mode |
| Phone, contacts, call log | Calling, caller names, missed calls |
| Bank SMS | Spending totals |
| Calendar | Morning briefing and night recap |
| Usage access | Screen time |
| Location | Weather |

---

## Project structure

```
app/src/main/java/com/personal/friday/
├── FridayOverlayService.kt    Keeps Friday running and connects everything
├── FridayAccessibilityService.kt
├── GeminiApiClient.kt
├── HotwordSpotter.kt          Offline wake word
├── actions/                   Apps, music, alarms, WhatsApp
├── assistant/                 Decides what a spoken sentence means
├── briefing/                  Morning briefing and night recap
├── chat/                      Friday chatting on your behalf
├── college/                   Timetable and lecture mode
├── detox/ and focus/          App limits and focus mode
├── expenses/                  Spending from bank SMS
├── meals/ and notes/          Reminders, tasks and memory
├── notifications/             Updates, VIPs, replies, plans
├── overlay/                   Bubble, whisper and card
├── privacy/                   Encryption and private screens
├── sentry/                    Edith and the reel guard
├── telephony/                 Contact matching and calls
└── widget/                    Home screen weather
```

Parsing and wording live in small files without Android code, so the tests in `app/src/test` run on any computer.

---

## Contributing

Feedback and pull requests are welcome. Fork the project, create a branch, and open a pull request.

## License

MIT, see [LICENSE](LICENSE). The Geist font is under the SIL Open Font License, see `licenses/`.

<div align="center">
<sub>Designed and developed by <b>Ayush Sharma</b></sub>
</div>
