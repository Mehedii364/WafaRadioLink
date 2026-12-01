# BUILD STATUS — WAFA RadioLink (2026-11-30)

> **সংস্করণ 1.3.0 — ট্রি সম্পূর্ণ। / Version 1.3.0 — tree COMPLETE.**
>
> **1.3.0 = WAFA রিব্র্যান্ড** (৩০ নভেম্বর ২০২৬): নাম WAFA RadioLink,
> WAFA থিম (emerald `#0B3D2E` + gold `#C9A227`), নতুন লঞ্চার আইকন।
> কোনো ফিচার বদলায়নি। প্যাকেজ নাম `com.mehedi364.radiolink` অপরিবর্তিত —
> আগের ইনস্টলের ওপর আপডেট হিসেবে বসবে, Firebase নিবন্ধনও আগেরটাই চলবে।

## কী আছে (What is complete)

- **Build skeleton**: Gradle (Kotlin DSL, Gradle 8.7, AGP 8.5.2, Kotlin 2.0.21),
  AndroidManifest, themes, adaptive launcher icon, placeholder
  `google-services.json`, `.gitignore`, GitHub Actions CI (setup-android@v4,
  JDK 17, debug + release APK artifacts). Gradle wrapper jar + scripts are
  the authentic Gradle 8.7.0 files (git blob SHAs verified).
- **Audio engine** (`audio/`): AudioEngine (AudioRecord 16 kHz, AEC/NS,
  mic gain, AudioTrack, roger beep, speaker/earpiece, audio focus),
  OpusCodec (MediaCodec Opus + PCM fallback), RogerBeep, AlertTone
  (SOS/ring alert tone), AudioRouter. AEC/NS এখন সেটিংস থেকে আলাদাভাবে
  চালু/বন্ধ করা যায়।
- **Shared models** (`data/Models.kt`): RadioMode, TalkMode (PTT /
  INTERCOM), Peer (with `hops`), ChannelInfo, PUBLIC_CHANNEL_COUNT = 16.
- **অনলাইন মোড** (`online/` + `net/`): WebRTC voice, Firebase signaling,
  channels, private rooms, AES-256-GCM crypto, packet codec (TTL + relay
  flag) — 8টি ফাইল + 4টি unit test। নতুন: অটো চ্যানেল স্ক্যান, রুম চ্যানেল
  সিঙ্ক (`RoomManager.roomChannel`), ring সিগন্যাল (`SIGNAL_RING`),
  TYPE_RING প্যাকেট।
- **অফলাইন মোড** (`offline/`): UDP voice, NSD discovery, Wi-Fi Direct,
  **মাল্টি-হপ রিলে + অটো-ব্রিজ (`MeshRelay`, `WifiBridge`-এর বদলে)** —
  5টি ফাইল। নতুন: `OfflineSession.sendRing()` ও SOS/ring রিসিভ কলব্যাক।
- **UI + wiring** (`ui/`, `data/AppState.kt`, `data/SettingsStore.kt`,
  `guard/`, `service/`, `MainActivity.kt`, `WAFA RadioLinkApp.kt`): 4টি স্ক্রিন,
  PTT বাটন, Guard Duty, foreground service, volume-down PTT, চ্যানেল
  স্ক্রিনে মেশ কার্ড (হপ সংখ্যা + রিলে সুইচ + অটো-ব্রিজ অবস্থা), পিয়ার
  তালিকায় সরাসরি/রিলে চিহ্ন — 18টি ফাইল। নতুন: অটো-স্ক্যান সুইচ,
  ইন্টারকম সুইচ, গার্ড স্ক্রিনে রিং বাটন, রুম স্ক্রিনে সিঙ্ক চ্যানেল,
  সেটিংসে AEC/NS সুইচ।
- **স্ট্রিং**: 99টি কী, ইংরেজি + বাংলা — দুই ভাষায় সম্পূর্ণ সমান (যাচাই করা হয়েছে)।
- **ডকুমেন্টেশন**: README.md + SETUP.md (বাংলা) + ARCHITECTURE.md (পূর্ণ স্পেসিফিকেশন) + CHANGELOG.md।

## v1.2.0-এ যা নতুন (29 Nov 2026)

- **অটো চ্যানেল স্ক্যান** — প্রতি ৩০ সেকেন্ডে CH 01–16 পুনঃস্ক্যান
  (`AppState` অটো-স্ক্যান লুপ), সুইচ হোম স্ক্রিনে, সেটিংসে সংরক্ষিত।
- **রুম চ্যানেল সিঙ্ক** — একই কোডে যারা যোগ দেয় সবাই একই চ্যানেলে যায়
  (নির্ধারণী ম্যাপিং `roomChannel(code) = code % 16 + 1`); লক করা চ্যানেল
  থাকলে সিঙ্ক বাদ যায় (best effort)।
- **রিং অ্যালার্ট** — অনলাইনে `ring` সিগন্যাল, অফলাইনে `TYPE_RING` (0x05)
  প্যাকেট (SOS-এর মতো ৩ বার পাঠানো হয়); প্রাপকের ফোনে জোরে ৩-বার্স্ট
  অ্যালার্ট টোন (`AlertTone`)। অফলাইন SOS-ও এখন SOS কার্ড + টোন দেয়।
- **২-ওয়ে ইন্টারকম** — ফুল-ডুপ্লেক্স TalkMode; PTT বাটন ইন্টারকমে
  নিষ্ক্রিয়; মোড/চ্যানেল/রুম বদলালেও ইন্টারকম চালু থাকে (৪ জায়গায়
  পুনরায় `beginTalking()`)।
- **AEC/NS টগল** — `AudioEngine` এখন সেটিংসের দুটি ফ্ল্যাগ মানে; ডিভাইসে
  সাপোর্ট না থাকলে আগের মতোই বাদ যায়।
- **পরীক্ষা** — ৪৭টি ইউনিট টেস্ট পাস (৩৩ পুরনো + ১৪ নতুন)।

## v1.1.0-এ যা নতুন (28 Nov 2026)

- **মাল্টি-হপ রিলে** — Wi-Fi Direct / UDP মাল্টিকাস্টে সর্বোচ্চ ৩ হপ
  (TTL=3), (senderId, seq) ডিডাপ ক্যাশ, ইকো গার্ড; রিলে নোড AES-256-GCM
  সাইফারটেক্সট ডিক্রিপ্ট না করে ফরওয়ার্ড করে।
- **অটো-ব্রিজ** — ব্রিজ মোডে LAN ↔ Wi-Fi Direct স্বয়ংক্রিয়ভাবে যুক্ত হয়।
- **বাগ সংশোধন (v1.0.0)** — দুটি বাগ একসাথে অফলাইন ভয়েস অচল করে
  রেখেছিল: (১) `OfflineSession.start()` কখনো ট্রান্সপোর্ট `start()` করত
  না; (২) `UdpVoiceTransport.start()`-এ `apply{}` ব্লকের ভেতরে `port`
  লেখায় সেটি সকেটের নিজের (অসংযুক্ত) পোর্ট -1-কে বোঝাত, ফলে bind()
  সবসময় "port out of range:-1" দিয়ে ব্যর্থ হতো। দুটিই ঠিক করা হয়েছে —
  এখন `OfflineSession.start()` দুটি ট্রান্সপোর্টই চালু করে এবং bind()
  সঠিক পোর্টে হয়।
- **সামঞ্জস্য** — v1.0.0 ফোনের লিগ্যাসি প্যাকেট শুধু ব্রিজ হয়, রিলে হয় না।
- **পরীক্ষা** — `MeshRelayTest` (12টি decide() টেস্ট, সকেট ছাড়া) +
  `MeshRelaySocketTest` (সত্যিকারের মাল্টিকাস্ট সকেট; মাল্টিকাস্ট
  লুপব্যাক না থাকলে skip হয়) + `PacketTest`-এ TTL টেস্ট।

## যাচাই (Verification)

- সব internal import যাচাই করা হয়েছে — `audio/*` ও `data/Models.kt`
  সহ সব ক্লাস resolve হয়।
- সব XML (manifest, themes, launcher icon, strings) parse হয়;
  `google-services.json` valid JSON।
- স্ট্রিং কী: 99টি, ইংরেজি ও বাংলা দুটোতেই সমান; কোডে ব্যবহৃত সব
  `R.string.*` কী-র সংজ্ঞা আছে।
- কোনো TODO/FIXME নেই, কোনো "SHA-256 encryption" লেখা নেই (শুধু
  "SHA-256 হ্যাশ" — PIN হ্যাশ ও PBKDF2 প্রসঙ্গে), কোনো "Bluetooth Mesh
  ভয়েস" দাবি নেই (শুধু "নেই" বলে সৎ নোট), কোনো hardcoded secret/API key নেই।
- Gradle সংস্করণ সামঞ্জস্যপূর্ণ (Gradle 8.7 / AGP 8.5.2 / Kotlin 2.0.21 /
  JDK 17); CI workflow setup-android@v4 ব্যবহার করে (v3 নয়)।
- **Kotlin কম্পাইল যাচাই (২৯ নভেম্বর ২০২৬):** Android-মুক্ত ফাইলগুলো
  (Packet, Crypto, MeshRelay, UdpVoiceTransport, RoomManager, RogerBeep,
  AlertTone — `android.util.Log`-এর জন্য একটি ছোট টেস্ট স্টাব সহ) kotlinc
  2.0.21 দিয়ে কম্পাইল হয়েছে, সব unit test পাস করেছে — মোট **৪৭টি**
  (CryptoTest 8, PacketTest 12, MeshRelayTest 12, MeshRelaySocketTest 2,
  RoomManagerTest 8, AlertToneTest 5)। Android-নির্ভর ফাইল
  (UI, AppState, OfflineSession, WAFA RadioLinkApp) এখানে কম্পাইল করা যায়নি
  — Android SDK নেই; সেগুলো হাতে পর্যালোচনা করা হয়েছে (ইন্টারকম
  পুনরায়-শুরু লজিকের গ্যাপ ধরা পড়ে ঠিক করা হয়েছে)।

## যা এখানে যাচাই করা যায়নি (Not verifiable in this environment)

- কোনো APK কম্পাইল করা হয়নি (Android SDK নেই) — প্রথম build GitHub
  Actions বা Android Studio-তে করতে হবে।
- বাস্তব ডিভাইসে অডিও/PTT/WebRTC/Wi-Fi Direct/মাল্টি-হপ রিলে পরীক্ষা
  করা হয়নি — SETUP.md §৫.৪-এর ৩-ফোন লাইন পরীক্ষা প্রথমে চালান।
- Firebase-এর সাথে live signaling পরীক্ষা করা হয়নি (placeholder
  google-services.json দিয়ে অনলাইন মোড no-op থাকে — আসল Firebase
  প্রজেক্টের ফাইল লাগবে, SETUP.md দেখুন)।

## জানা সীমাবদ্ধতা (Known limitations — README-তেও লেখা)

- TURN সার্ভার নেই — কঠিন NAT-এর পেছনে অনলাইন P2P ব্যর্থ হতে পারে।
- অনলাইন রুম WebRTC mesh — ছোট গ্রুপের (~8 জন) জন্য ভালো।
- অফলাইন ভয়েস Wi-Fi-ভিত্তিক — Bluetooth দিয়ে ভয়েস নেই।
- Opus ডিভাইসের codec-এর উপর নির্ভরশীল — না থাকলে PCM fallback।
- Wi-Fi Direct আচরণ প্রস্তুতকারক ভেদে ভিন্ন হতে পারে।
- রিলে ফ্লাডিং — প্রতিটি প্যাকেট প্রতিটি ফোনে একবার করে যায়; বড় দলে
  (৮ জনের বেশি) ট্র্যাফিক বাড়ে।
- ইন্টারকমে ইকো হতে পারে — মাইক সবসময় খোলা থাকে; হার্ডওয়্যার ইকো
  ক্যান্সেলেশন নেই এমন ফোনে স্পিকারের শব্দ আবার মাইকে ঢুকে ইকো/হুইসেল
  হতে পারে — তখন ইয়ারপিস ব্যবহার করুন বা PTT মোডে ফিরে যান।
