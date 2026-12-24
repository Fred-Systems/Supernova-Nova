# Strata Launcher

> v0.4.1 adds: per-app admin lock (Locked apps, kashris message), app limits
> (focus schedules, daily/weekly, bedtime), an animated live weather wallpaper,
> builtin widgets first in the picker with previews, a default clock/weather/
> zmanim/event home widget, category tabs auto-sorted by default, an agent that
> can customize the launcher itself, T9 + home typing + D-pad navigation,
> Safe Mode filtering the home screen, and swipe-down opening the feed.

This fork starts from the open-source launcher it grew out of (AGPL-3.0,
see LICENSE) and adds a Strata layer on top of the same launcher.
Everything below is in
`Settings > Strata` unless noted, and all of it follows the launcher's own
style: surfaces, shapes and type come from the existing theme engine, and
the new screens use the same sheet, pill and card drawables.

## Safe Mode

- Set a code, pick the apps allowed inside (blank is allowed: Safe Mode
  starts with no apps), then lock it.
- While locked, only those apps appear in the drawer, search and pickers.
  Hidden and locked-out apps never show in the widget picker or the
  activities picker. Your own layout lock works as it does outside Safe
  Mode (it is kept on the way in and put back on the way out; Safe Mode
  does not force it on).
- The search bar inside Safe Mode shows where setup says: on the home
  screen, in the app drawer, or both. At least one always stays on (the
  drawer bar by default, the home bar off), since typing the code there
  is a way out.
- Leaving needs the code again. Entry points: the top-corner SAFE button,
  the "Safe Mode" app icon, and Settings > Strata > Safe Mode.
- Settings can be locked behind a code: Safe setup's own option inside
  Safe Mode, and the restricted area's Options can lock it outside Safe
  Mode too (the restricted code). With Strata's accessibility service
  on, the lock catches Settings from any launcher; inside Safe Mode it
  always asks for the Safe Mode code, never a different one.
- The AI and AI wallpapers can each be hidden behind the same code
  (toggles in Safe Mode setup); unhiding needs the code.

## AI assistant and agent

- The AI button (top corner) or the "Strata AI" icon opens the assistant.
  First open asks for its name (suggestions or your own) and an avatar
  colour; the avatar is drawn live and breathes while it works.
- Avatar: a DiceBear face by default (a random one is generated for new
  users). The picker opens with DiceBear suggestions ("More suggestions"
  for another batch), a Describe-it box the assistant designs from, and
  Avatar Options with the original drawn faces plus the custom builder.
  Asking in chat or agent mode ("give me a pixel-art robot with blue
  eyes", "change the background to blue") designs and previews one the
  same way, in every mode. The avatar mirrors the real work — idle,
  thinking, tool steps, working, responding, a hop on completion, a
  small shake on error — and can be hidden in AI settings.
- Default provider is Pollinations: free, no sign-up, no key. Also
  supported: OpenAI, Claude (Anthropic), Gemini, OpenRouter, NVIDIA NIM,
  Groq, DeepSeek, Mistral, Together, and any OpenAI-compatible server.
  Save several keys per provider, rotate between them, fetch the
  provider's live model list, and switch model any time.
- No emojis in the AI layer. The assistant's soul is a real, editable
  SOUL.md (Settings in the AI screen: edit it, or reset it to the
  original). Changing it is announced in chat.
- Memory: the assistant learns durable facts in personalized chats
  ("remember ...", "forget ...", "what do you remember") and profiles you
  quietly from those chats. Memory is a plain editable list in the AI
  screen: add, change or delete anything, or tell the assistant to forget.
- Chats: one main chat (clearable), any number of side chats (deletable),
  and a temporary chat that uses no memory, saves nothing and vanishes
  unless you tap "Add as side chat". The temporary chat has its own
  Personalize switch: memory in, still nothing saved or learned.
- Agent mode: ask the assistant to do something on the phone. With
  Strata turned on in Accessibility settings it opens apps, taps,
  types, swipes, calls and messages, OpenPhoneUse-style, with the live
  screen in the chat, a Stop button, a Minimize button (floating panel,
  needs Display over other apps) and a field to redirect it mid-task.
  A small floating Stop button (on by default) also sits over everything
  while it works — drag it to move it, tap it to stop. It verifies the
  screen before declaring a task done, so multi-part goals finish whole.
  Screenshots and screen recording (saved to Movies) are built in.
- Background thinking: replies keep coming after you leave the chat and
  arrive as notifications. Scheduled and timed tasks (one-off or daily,
  chat or agent) run in the background and notify with the result.
- AI feed posts: with a provider connected, turn on AI feed posts and set
  a topic and length. About one post a day is written in the background
  (from your interests and the day's news, or your topic), with an image
  prompt; read and generate more in the AI screen's Feed posts.
- Search has an "Ask AI" row for any query.

## AI wallpapers

- Generate images free through Pollinations (no sign-up, no key):
  describe, generate, preview, then save to wallpaper options, save to
  the gallery, and/or set as home, lock or both wallpapers.
- Personal wallpaper options live in the app's files and are listed for
  reuse. The whole feature can be hidden behind the Safe Mode code.

## Weather, Zmanim and dynamic wallpapers

- Weather widget and Zmanim widget (offline solar calculation: Alos,
  sunrise, Shema, Chatzos, Mincha Gedola, sunset, Tzeis) from your
  location. Weather comes from Open-Meteo (free, no key).
- A "Status bar" widget: clock, date and battery as a home-screen widget.
- Dynamic wallpapers: generated on device to match the weather and time
  of day (sunny, cloudy, rain, rainy night, snow, storm, fog, sunset,
  clear night...), with an optional fresh one every day. Saved under
  wallpaper options too.

## Widgets and corners

- Every Strata widget (apps area, carousel, clock, weather, zmanim,
  status bar, quick tiles, notifications, world clock, home clock) gets
  its corner shape from the widget corner setting: Rounded (28dp, the
  traditional widget radius) by
  default, Square and Pill presets, and a slider from 0 to 40dp. Each
  widget can have its own, from its menu (Corners).
- Widgets survive going away and coming back: the start-up sweep only
  reclaims bindings the loaded layout does not reference, and returning
  refreshes every widget instead of leaving it blank.
- The apps area widget holds an app grid you can shape by touch: hold an
  app for its menu (App info, Edit, Remove, Widget settings) and drag it
  to rearrange, out to the home screen, or into another apps area; drag
  an app from the home screen or the drawer onto the widget to put it in.

## Home role

- If another launcher takes the home role over, the launcher says so when
  it is next on screen (Set as home), and a notification after a reboot or
  an app update offers it back.

## Smart search

- Searches apps and folders as before, plus contacts (with call, message
  and view actions), SMS threads (sender shown by contact name, needs the
  SMS permission asked in Settings), files, web, calculator, and a dial
  row for typed numbers. T9 keypad matching: type 8388464 to find
  Testing. On QWERTY keyboards typing goes straight into search.
- Browser search (Settings > Search) is its own switch: the "Search
  with..." web rows and searching the web on Enter. The restricted area
  can force it hidden everywhere (and hide its setting) until the admin
  code brings it back. The search window opens as a floating window by
  default (Immersive is still a choice).

## Usage statistics and habits

- Asked once, opt-in. With Android usage access allowed: minutes per app
  and per category, launches, unlocks and totals over 1 day, 7 days,
  30 days, 90 days, 1 year or all time.
- The launcher records when you open apps (hour and weekday, on device).
  With "Smart dock from habits" on, the dock reorders itself to the apps
  predicted for the current hour and day.

## Updates and preset

- Settings > Strata > Check for updates looks at this repository's latest
  release; a newer APK downloads and installs from one button.
- First-run setup offers a fixed 3 by 4 grid at 180% icons next to the
  device sizes, plus the bundled exported preset (the saved setup that
  shipped with this fork) on the last step and in Settings. Applying it
  goes through the normal backup restore.
- The default theme is dark; switch it any time in Style.

## Permissions the Strata layer asks for

All asked contextually, never at startup: Location (weather widget,
Zmanim, dynamic wallpapers), SMS read (message search), usage access
(statistics), notifications (background AI replies), accessibility
(agent screen control), overlay (minimized agent panel), microphone
(screen recording audio). API keys, the Safe Mode code, chats and memory
stay in a device-local store and never enter a backup export.
