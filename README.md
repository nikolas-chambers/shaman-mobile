# shaman-mobile

The phone and tablet client for [shaman-cli](https://github.com/nikolas-chambers/shaman-cli):
start, steer, approve and review coding sessions running on your own machine — or
entirely on the phone — from Android and iPhone.

Status: **pre-alpha, Android only.** The rest of this page is the plan; this is what works today.

## Works today (Android)

- Pair by scanning the `shaman serve --pair=app` QR code, or by typing the URL and token.
- Chat: streamed replies with light markdown, tool calls as cards, a thinking spinner, and a
  Claude-style composer (two-line box; + for model, effort, agent and chat settings; mic;
  Stop while a reply runs, including one already running when you open the chat). Messages
  sent while a reply runs are queued. Reopening a chat lands at the bottom, or where you were.
  Long-press a message to copy it, or to edit and resend / retry your last one (the server
  rolls back that turn, files included).
- Permission requests answered inline (Allow once / Always / Deny); question prompts.
- Recents in the drawer (long-press a chat to rename or delete it); per-chat model, effort,
  agent and personality chips.
- If a stream drops, the app follows the reply on `/event` until it ends.
- A searchable native model catalog (shaman's C++ core plus the curated model DB).
- An alpha voice assistant: push-to-talk or wake word, spoken replies (pick a voice and pitch in Settings), and a floating bubble.
- The token is encrypted with an Android Keystore key and excluded from backups.

- **Native shaman (beta):** the same agent the CLI runs, built into the app. Add a provider key
  under Connections → On this phone and chats run on the phone, no server. It works in a
  private folder inside the app and asks before editing files or running commands. HTTP goes
  through Android's own stack (`native/android/shaman_http_jni.cpp`); MCP sign-in is not
  available there yet.

Not built yet: iOS, push notifications, edit/retry for phone chats, photos in chat (next),
then Claude Code and opencode as agents through `shaman serve`.

## Three modes

1. **Remote coding (the centre of gravity).** Run `shaman serve` (or
   `shaman web --pair=app`) on your PC/Mac/server, scan the QR code in the app,
   and drive that machine's sessions: steering, permission approvals, question
   prompts, diffs and terminal output, push notifications when a task finishes
   or needs you. The host stays yours — transcripts never leave it.
2. **API-key chatbot.** No host needed. Paste your own provider API key
   (stored only in the phone's secure enclave/keystore) and chat directly:
   leader apps gate their best features behind subscriptions and refuse API
   keys; shaman-mobile makes bring-your-own-key first-class.
3. **Termux on the go (Android).** Run the real `shaman` CLI locally in Termux
   on the phone itself — the phone *is* the dev machine — and attach this app
   to it over localhost. No leader offers on-device agent coding like this.

## Goals: how we 1-up the leaders

Research (2026): Claude and Codex phones are supervised remote controls for
cloud sessions or a paired host over a vendor relay (transcripts stored
server-side, paid plans required, API keys excluded); Cursor's app is iOS-only
beta with no editor; OpenCode's phone story is a squeezed desktop web shell +
pair-links with documented notification/review gaps. Shaman's opening:

- **Your machine, your keys, no account.** Direct LAN/Tailscale pairing to
  `shaman serve`; nothing routes through a vendor relay, no subscription gate,
  API keys welcome. Privacy by topology, auditable open-source client.
- **The phone can be the dev machine.** Termux mode runs the full agent
  (tools, sandbox, git) on-device — leaders structurally cannot offer this.
- **Resume that actually resumes.** Monotonic SSE event ids, bounded replay and
  snapshot fallback, push deep-links straight to the waiting approval — built
  for killed sockets and backgrounded apps, the exact failure modes documented
  in OpenCode/Claude/Codex mobile usage.
- **Mobile-native shell, not a shrunk desktop.** Recents inbox, touch-first diff
  review (no hover), tablet two-pane layout, composer controls that never
  surrender send/stop.
- **Cost you can see.** Per-model prices/limits and credit state from shaman's
  curated model DB, on the phone — route follow-ups to a cheap model in one tap.
- **Offline-tolerant.** Queue prompts offline; replay on reconnect. Host online/
  asleep/unreachable is shown honestly instead of discovered after a missed push.
- **Jarvis mode (alpha tab).** Voice-first, Iron-Man-style operation: push-to-talk
  (wake word opt-in) to speak tasks hands-free, spoken reviews ("214 passed, 1
  failed — auth token race"), voice approvals with readback confirmation
  (destructive actions always require biometric/PIN confirm, never voice alone),
  proactive briefings ("CI broke on main — want me to fix it?"), lock-screen and
  earbud controls. Leaders offer voice *chat/calls*; nobody offers the full
  hands-free supervision loop. Experimental by design, labelled alpha in-app.

## Architecture

- One cross-platform client codebase for phone + tablet on Android and iOS,
  built as a **client to the CLI**: `shaman serve` (on a PC, Mac, Linux box, or
  Termux on the phone itself) is the backend; the client speaks its HTTP + SSE
  API. The same client is intended to run on desktop (PC/Mac/Linux) as a UI
  shell later, alongside the existing `shaman web` and `shaman-desktop` WebView
  front ends. The responsive web UI served by `shaman serve` remains the
  universal fallback.
- **Native shaman** (`native/android/`): all of shaman-cli's C++ core, cross-compiled into
  `libshaman_jni.so`, minus the parts that need curl or OpenSSL. `shaman_http_jni.cpp`
  implements shaman's HTTP over `NativeHttp.java`; `shaman_engine.cpp` runs turns and
  sends the same events as `shaman serve`, so `MainActivity.onEvent` draws both.
- Build: `android/build-apk.sh` (no Gradle). The native part builds incrementally in
  `android/build-native/`; set `JOBS` to change parallelism (default 2).
- Credentials (pairing token, API keys) only in iOS Keychain / Android Keystore,
  excluded from backups (done on Android); biometric gating is planned.
- Pairing: `shaman://connect?url=&token=&name=` QR from `shaman --pair=app` is a
  short-lived bootstrap secret — exchanged for a per-device credential,
  revocable from the CLI (`shaman serve` device list).
- Distribution: signed APK + Play internal testing on Android; TestFlight on
  iOS; public stores after the closed-test gates. Signing keys live outside
  source control.

## Server prerequisites (shaman-cli side)

- Per-session monotonic SSE event ids + bounded replay buffer + snapshot event
  on cursor expiry (`Last-Event-ID` resume).
- Push registration (APNs/FCM) with deep links to sessions/approvals.
- Pairing hardening: single-use expiring bootstrap, per-device credentials,
  CLI-side revocation and device list.

## Related

- Client: this repo (`shaman-mobile`)
- Agent/server: [nikolas-chambers/shaman-cli](https://github.com/nikolas-chambers/shaman-cli)
  (`shaman serve`, `shaman web --pair=app`, Termux builds)
- License: MIT
