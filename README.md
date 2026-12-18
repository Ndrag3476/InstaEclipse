<div align="center">
  <img src="assets/logo.png" alt="InstaEclipse" width="120" />
  <h1>InstaEclipse</h1>
  <p><b>Instagram, the way you want it.</b><br/>
  A Vector (Xposed) module for privacy, downloads, a cleaner feed, smarter stories and DMs, and your own look. Everything is a switch inside Instagram.</p>

  <p>
    <a href="https://t.me/Eclipse_mods_a"><img alt="Telegram channel" src="https://img.shields.io/badge/Telegram-Announcements-26A5E4?style=for-the-badge&logo=telegram&labelColor=0d0d0d"/></a>
    <a href="https://t.me/EclipseMods_Discussion"><img alt="Telegram group" src="https://img.shields.io/badge/Telegram-Chat-26A5E4?style=for-the-badge&logo=telegram&labelColor=0d0d0d"/></a>
    <a href="https://discord.gg/4WQdnRy5pq"><img alt="Discord" src="https://img.shields.io/badge/Discord-Join-5865F2?style=for-the-badge&logo=discord&labelColor=0d0d0d"/></a>
    <a href="https://ko-fi.com/eclipsemodsdev"><img alt="Support on Ko-fi" src="https://img.shields.io/badge/Ko--fi-Support-FF6433?style=for-the-badge&logo=kofi&labelColor=0d0d0d"/></a>
    <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/License-GPL--3.0-1a1a2e?style=for-the-badge&labelColor=0d0d0d"/></a>
  </p>

  <p>
    <a href="#features">Features</a> •
    <a href="#compatibility">Compatibility</a> •
    <a href="#installation">Installation</a> •
    <a href="#using-it">Using it</a> •
    <a href="#faq">FAQ</a> •
    <a href="#community">Community</a> •
    <a href="#support-the-project">Support</a> •
    <a href="#contributors">Contributors</a>
  </p>
</div>

<div align="center">

<img src="assets/screens.png" width="820" alt="The InstaEclipse app, all features, and the menu inside Instagram"/>

</div>

---

## What is it

InstaEclipse is a module for [Vector](https://github.com/JingMatrix/Vector), the Xposed framework formerly known as LSPosed (rooted phones), and [LSPatch](https://github.com/JingMatrix/LSPatch) (no root). Long press the Explore (search) tab inside Instagram and the InstaEclipse menu slides up. Flip what you want, and most things apply right away.

It comes with a companion app too. That is where you see whether the module is running, read its logs, back up your settings, edit themes, and get help.

Under the hood, InstaEclipse uses [DexKit](https://github.com/LuckyPray/DexKit) to find what it needs inside Instagram every time Instagram updates, instead of relying on names that change with each build. So when Instagram ships a new version, most features keep working without waiting for a module update.

> InstaEclipse is a personal, educational project. It is not affiliated with Meta or Instagram. See the [Disclaimer](DISCLAIMER.md).

---

## Features

Everything here is a switch in the menu. Tap a section to open it.

<details>
<summary><b>👻 Ghost Mode</b>: browse without leaving footprints</summary>

<br/>

| Feature | What it does |
|---|---|
| Hide DM seen | Read messages without sending a read receipt |
| Read receipts for specific chats | Keep Hide DM seen on for everyone, but still send "Seen" in the chats you pick (set it from the chat's InstaEclipse menu) |
| Hide typing indicator | Type without the other person seeing the dots |
| Hide story views | Watch stories without appearing in the viewer list |
| Mark a story as seen | Send the view for one story on purpose, from the story menu |
| Hide live presence | Join lives without being counted |
| Bypass screenshot detection | Screenshot disappearing media without the other person being told |
| Hide view once opened | Open view once media without marking it as opened |
| Spoof last seen | Freeze your "active" status |
| Airplane mode | Appear offline: Instagram stops its live connection while you browse |
| Quick toggle | Turn Ghost Mode on and off from a ghost icon next to your inbox |

</details>

<details>
<summary><b>💬 Messages</b>: keep what matters in your chats</summary>

<br/>

| Feature | What it does |
|---|---|
| Keep disappearing messages | Stop ephemeral messages from deleting themselves |
| Log unsent messages | When someone unsends a message, keep a private copy, grouped per chat and named after it |
| Edit history | See every earlier version of a message that was edited |
| Chat export | Export a chat to a readable HTML page with replies, reactions, edit history and optional media |
| Jump to first message | Scroll a chat all the way back to its first message |
| Ask before calling | Tapping a chat's audio or video call button asks first, so calls never start by accident |
| Allow screenshots in DMs | Take screenshots where Instagram blocks them |
| Unlock view once and view twice | Replay view once media instead of it disappearing |
| Voice message downloads | Save voice messages, named by sender |
| Sticker and GIF downloads | Save stickers and GIFs from chats in their original format, named by sender |
| DM photos and videos | Instagram's Save on a photo or video in a chat goes through InstaEclipse: named after the sender, in their folder, at the best quality |
| Translate messages | Send a message to your translator app from its long press menu (under More) |
| Unsend multiple messages | Long press one of your messages, then More, Unsend multiple: check your messages right in the chat and unsend them all at once |
| Hide specific chats | Hide chats from your inbox and manage them later |
| Hide the Notes tray | Remove Notes from the top of your inbox |
| Hide suggested accounts | Remove the "Suggested for you" accounts under your chats |
| Hide Blend in chats | Remove the Blend button from the chat header |
| Hide "Create group" | Remove it from the share sheet |

All chat tools live in one InstaEclipse button in the chat header, next to the back arrow.

</details>

<details>
<summary><b>📖 Stories</b>: see everything a story holds</summary>

<br/>

| Feature | What it does |
|---|---|
| Story Info | Exact posted, expiry and edit times, music, location, hashtags, reshared from, original post or reel, posting app, alt text, size, countdowns, questions, Add Yours (exact joined count and top people), paid partnership and collaborators. Tap any line to copy it |
| Music links | Open the song in Spotify, YouTube Music or Apple Music, from Story Info, or from Media info on posts and reels |
| Poll, slider and quiz results | Results drawn as bars, your own answer marked, and the correct quiz answer in green |
| Copy story links | Copy the links from link stickers, or pick from a list when there are several |
| Story tray | Make the story tray smaller so more stories fit in a row, and color the ring around unseen stories with a real color picker: Instagram's colors, one color or a gradient of 2 to 4 colors, with presets, sliders and hex |
| Hide the story tray | Keep the feed, lose the story row |
| View story mentions | See every @mention at once. Tap to copy, hold to open the profile |
| Search your story viewers | A search box over your viewer list |
| Disable story auto swipe | Stories stop advancing on their own |
| Download a whole highlight | From the highlight's long press menu |

</details>

<details>
<summary><b>🎬 Reels</b>: watch on your terms</summary>

<br/>

| Feature | What it does |
|---|---|
| Playback speed | 0.5x to 3x for reels, stories and feed videos |
| Hold for slow motion | Hold the left side of a reel for 0.5x, the right side for 2x |
| Always show the seek bar | Scrub through any reel |
| Reels auto scroll | Move to the next reel when one ends |
| Lock Reels scrolling | Stop accidental swipes |
| Reels limit | Reels close after a number of Reels or minutes you choose, and open again after a break |

</details>

<details>
<summary><b>📥 Downloads and media</b>: save and share anything</summary>

<br/>

| Feature | What it does |
|---|---|
| Download posts, reels and stories | Single photos, full carousels, reels, and stories (your own included, with music), always at the best quality available. A carousel offers the slide on screen, all slides, or a pick |
| Download a whole profile | Download all of a profile's posts, or just the newest 12, 30, 50, 100 or any number, from its ⋮ menu |
| Save video frame | Step through a video one frame at a time and save the frame as a full-resolution PNG, in true colors |
| Download profile pictures | Long press a profile picture to see the full-size original, square, and save it |
| Audio only | Save just the audio of a video or reel as .m4a, including a post's music |
| Copy media link | Copy the direct link for a post, reel or a single carousel slide |
| Copy image | Copy a photo straight to the clipboard |
| Media info | Resolution, file size, the song with streaming links, and an option to open the file in another app |
| Download with InstaEclipse | Share a post or reel link from any app to download it |
| Story cache | Keep stories you watched for 24 hours, so you can save ones that expired |
| Media Center | Everything InstaEclipse saved, newest first: photos, videos and albums with who posted them, when, the caption, and the downloads that failed with Try again. Search, filter by type or account, share or delete, right in the app or from Instagram |
| Save Instants | Long press an Instant to save it |
| Instants history | Keep the Instants you open, privately on your phone, and look back at them later |
| Upload Instant from gallery | Send a picture from your gallery as an Instant |
| Download folder | Choose the folder, sort into a folder per account, and add the date to file names. If the InstaEclipse app can't be reached (asleep or not allowed to autostart), downloads still save: to your folder when it's inside Download, otherwise to Download |

</details>

<details>
<summary><b>🎞️ Quality</b>: the best Instagram has</summary>

<br/>

| Feature | What it does |
|---|---|
| Force Reels quality | Pick a fixed quality (Auto, 360p to 1080p, or Max) |
| High resolution images | Load the sharpest version of every photo |
| Max upload quality | Always upload at the highest quality |
| Spoof device | Instagram sees a Pixel 11 Pro XL or Galaxy S26 Ultra, which unlocks HDR video downloads and other features it limits to those phones. Adds the matching developer options |

</details>

<details>
<summary><b>✨ Feed</b>: see the people you actually follow</summary>

<br/>

| Feature | What it does |
|---|---|
| Following only feed | Show only posts from accounts you follow |
| Hide suggestions | Remove suggested posts, reels and accounts |
| Hide Threads suggestions | Drop the Threads promos |
| Hide posts you already liked | Skip what you have seen |
| Hide community notes | Remove notes added under posts and reels |
| Disable Discover People | Remove the "people you may know" row |
| Always show full captions | No more "... more" |
| Exact dates | "17 Oct 2026 07:36" instead of "2h ago", in the date format you pick (presets or your own pattern) |
| Photo zoom | Long press a photo to zoom in |
| Rounded posts | Round the corners of photos and videos in the feed (8 to 24 dp) |
| Ask before refreshing | Pulling the home feed down asks before it reloads, so an accidental pull doesn't lose your place |
| Disable video autoplay | Videos wait for a tap |

</details>

<details>
<summary><b>❤️ Likes, comments and profiles</b></summary>

<br/>

| Feature | What it does |
|---|---|
| Disable double tap to like | No accidental likes, in posts, comments and DMs |
| Undo a like | A few seconds to take a like back |
| Edit counts on your posts | Change the likes, comments, reposts and shares shown on your own posts from their ⋮ menu; shown only on your phone |
| Ask before liking | A like is sent only after you confirm it, and the heart stays empty until you do |
| Ask before following | A follow is sent only after you confirm it |
| Disable repost | Keep the repost button from reposting |
| Comment search | Search a post's comments, load them all (on Reels the sheet opens to full height so every comment loads), and export them |
| Copy comments and captions | Copy any comment, or a caption with or without hashtags |
| Translate | Translate captions, comments and chat messages with your own translator app |
| Save comment GIFs and images | Download the media in comments |
| Profile menu tools | Copy a profile's username or bio, or download its posts (all, or the newest ones), from its ⋮ menu |
| Profile spoofer | Change how your own profile looks to you: name, username, bio, profile picture, post / follower / following counts and a verified badge, with a live preview editor; shown only on your own profile on your phone, nothing is sent to Instagram |
| Profile analyzer | Put a profile on your watchlist and analyze it from its ⋮ menu: its Followers and Following are loaded and compared with the last analysis, showing who it newly followed or unfollowed and who followed or stopped following it, with a dated change log per profile |
| "Follows you" label | See on any profile whether they follow you back |
| Fancy bio fonts | The bio's "Change font" button picks a style for what you type next: bold, italic, script, monospace and more; strikethrough and underline work in any language |
| Follower toast | A quick message when you open a profile |
| Export followers and following | Save the whole list as CSV |
| Followers history | See who unfollowed you and who followed you since your last check |
| Analyzer | Your own followers and following over time: who's new, who left, who doesn't follow back, name and picture changes, and a 14-day chart. It only notes what Instagram already shows you and stays on your phone |
| Saved on your profile | A Saved button right on your profile |
| Lock Saved collections | Put a passcode on a collection |
| Hide the Threads button | Remove it from profiles |

</details>

<details>
<summary><b>🧭 Navigation</b>: arrange Instagram's tabs</summary>

<br/>

| Feature | What it does |
|---|---|
| Hide tabs | Hide Home, Reels, Create, Messages, Activity or Profile |
| Tab order | Put the bottom tabs in any order |
| Startup tab | Choose which tab Instagram opens on |
| Disable swipe to camera | Stop the camera from opening on a swipe |
| Back leaves Home | On the home feed, Back leaves Instagram instead of scrolling to the top |

</details>

<details>
<summary><b>🔒 Privacy and security</b></summary>

<br/>

| Feature | What it does |
|---|---|
| Lock the whole app | Passcode or fingerprint to open Instagram |
| Lock DMs | Lock just the inbox, and optionally lock it again every time you leave |
| Block ads and analytics | Drop sponsored posts and tracking calls |
| Disable tracking links | Strip only the tracking parts from links you share |
| Don't save searches | Profiles, tags and places you open from Search stay out of Recent, on the phone and on Instagram's server |
| Location spoofing | Pick any place on a map; Instagram sees that location everywhere |

</details>

<details>
<summary><b>🎨 Appearance</b>: make it yours</summary>

<br/>

| Feature | What it does |
|---|---|
| Custom theme | Presets or your own colors for every part of the app, applied live |
| Light and dark themes | Every theme has both versions and follows your phone |
| Edge to edge | Instagram uses the whole screen, also behind the clock and the navigation buttons |
| Themed menus | InstaEclipse's own menus, toggles and dialogs use your theme's accent color |
| Custom font | Use any .ttf or .otf across the app |
| Custom emoji | Swap in another emoji font |

</details>

<details>
<summary><b>🧘 Distraction Free</b>: quiet the parts that pull you in</summary>

<br/>

| Feature | What it does |
|---|---|
| Turn off sections | Stories, Feed, Reels (or all Reels except in DMs), Explore and Comments, one by one |
| Focus schedule | Only messages work on the days and times you pick. It can't be changed while it runs |
| Extreme mode | Lock those choices in until you reinstall |
| Remove Meta AI | Take Meta AI out of search, chats and reels |
| Hide onboarding prompts | Skip the nag screens |
| Hide Instagram Plus upsells | No more Plus prompts |
| Hide Instants | Remove the stack of Instants floating over the app |

</details>

<details>
<summary><b>🛠️ App, accounts and tools</b></summary>

<br/>

| Feature | What it does |
|---|---|
| Developer Options | Instagram's hidden internal panel, with config import, export and a known good default |
| Unlimited accounts | Add more accounts than Instagram allows |
| Open links externally | Use your own browser instead of Instagram's |
| Custom share domain | Share links with a different domain |
| Notification fix | Repair notifications that stopped arriving |
| Auto clear cache | Clear Instagram's media cache once it gets too big |
| Backup and restore | All settings to a file and back |
| Back up data | Deleted messages, analyzed profiles, followers history, hidden chats and edited post counts in one file, restored in one tap after reinstalling |
| Feature toasts | See which features loaded when Instagram starts |

</details>

<details>
<summary><b>📱 Companion app</b></summary>

<br/>

| Feature | What it does |
|---|---|
| Home dashboard | Module status, Instagram version, quick launch and restart, and your pinned shortcuts |
| Feature search | Find any switch by name |
| Instant sync | Switches flipped in the app apply in Instagram right away, and the two menus stay in step |
| Setup checks | Asks to let the app run in the background when you choose a download folder, and to choose the folder again if its access was lost |
| Live logs | Hook status from Instagram and the app, no adb needed |
| Help | Frequently asked questions, setup links for Vector and LSPatch, and the community |
| 18 languages | English, Arabic, Azerbaijani, Chinese (Simplified and Traditional), French, German, Greek, Hebrew, Indonesian, Italian, Polish, Portuguese, Russian, Spanish, Swedish, Turkish and Vietnamese |

</details>

---

## Compatibility

| | |
|---|---|
| **Tested on** | Instagram `459.0.0.39.68` |
| **Get this version** | [Instagram 459.0.0.39.68 on APKMirror](https://www.apkmirror.com/apk/instagram/instagram-instagram/instagram-459-0-0-39-68-release/) |
| **Survives updates** | Yes, DexKit finds what it needs at runtime |
| **Android** | 9 and newer |
| **Frameworks** | Vector 2.2 or newer (root), LSPatch 1.0 or newer (no root). Frameworks without API 102 aren't supported |

A big Instagram update can still knock a feature out until it is patched. If a feature you turned on could not attach, the menu inside Instagram says so at the top; tap it to see which one. If something breaks right after an update, check the [Telegram channel](https://t.me/Eclipse_mods_a) first.

---

## Installation

> Get Instagram [459.0.0.39.68 from APKMirror](https://www.apkmirror.com/apk/instagram/instagram-instagram/instagram-459-0-0-39-68-release/) rather than the Play Store. The Play build is not always fully supported.

Download the latest APK from [**get.eclipsemods.com**](https://get.eclipsemods.com/instaeclipse), then follow the path for your phone.

### Rooted, with Vector

> Needs [Vector](https://github.com/JingMatrix/Vector/releases/latest) 2.2 or newer, JingMatrix's Xposed framework.

1. **Install InstaEclipse** from the APK you downloaded.
2. **Enable the module.** In the Vector manager, open Modules, enable InstaEclipse and tick Instagram.
3. **Restart Instagram.** Force stop it and open it again.
4. **Open the menu.** Long press the Explore (search) tab.

> [!CAUTION]
> Using Hide My Applist? Do not hide InstaEclipse from Instagram. Instagram needs to see it, or the menu text goes missing and features stop working.

### No root, in one tap (built in)

> No extra app needed. InstaEclipse patches Instagram for you. The patched app has its own signature, so the official Instagram has to be removed first.

1. **Install InstaEclipse** from the APK.
2. **Open Patch Instagram.** In the InstaEclipse app, go to Help and tap **No root: patch Instagram**.
3. **Pick your Instagram file**: a base APK, a split set, or an `.apkm` / `.apks` / `.xapk` bundle.
4. **Patch and install.** Watch the steps, then confirm the install prompt.
5. **Open the menu.** Long press the Explore (search) tab.

> **Save instead of install.** On the patch screen, turn on **Save the patched file instead of installing** and choose a folder.

> **Links opening in your browser?** Re-signing breaks Android's link verification, so Instagram links can open externally. After patching, tap **Enable link handling** on the success screen to send them back to the app (via Shizuku if it is running, otherwise it opens the system setting).

### No root, with LSPatch

> Prefer to patch yourself? Needs [JingMatrix's LSPatch](https://github.com/JingMatrix/LSPatch/releases/latest) 1.0 or newer.

1. **Install InstaEclipse** from the APK.
2. **Install LSPatch** (the JingMatrix fork).
3. **Patch Instagram.** In LSPatch, tap **+**, pick the Instagram APK or the installed app, choose **Local Patch Mode**, turn on **Inject loader dex**, set **Signature bypass** to the level that keeps the original signature, then tap **Start Patch**.
4. **Install the patched APK** and log in.
5. **Enable the module.** In LSPatch, open Manage, pick Instagram, open Modules and enable InstaEclipse.
6. **Open the menu.** Long press the Explore (search) tab.

There is also a [step by step guide](https://t.me/EclipseMods_Discussion) in the community.

---

## Using it

- **Open the menu:** long press the Explore (search) tab inside Instagram.
- **Find things:** sections are grouped into Appearance, Privacy, Media, Social and Tools. Each shows how many of its switches are on.
- **Chat tools:** open any chat and tap the InstaEclipse button next to the back arrow.
- **Story tools:** open a story and tap its ⋯ menu for Story Info, links, mentions and results.
- **Back:** the phone's back button steps back one page at a time.

---

## FAQ

**A feature is not doing anything.**
Disable and enable the module again in Vector or LSPatch, then force stop and reopen Instagram.

**The text in the InstaEclipse menus is missing.**
Turn off Hide My Applist (HMA) for Instagram. InstaEclipse reads its text from its own app, and HMA hides it.

**Some features will not work even when they are on.**
Instagram's own config can block them. Open Developer Options and choose Restore Default Config. The same config is also on [Telegram](https://t.me/Eclipse_mods_a).

**Developer Options labels show up as numbers.**
That happens on Instagram's Stable build. Use a Beta or Alpha build from APKMirror.

**I turned on Distraction Free but the content is still there.**
Force stop Instagram and clear its cache, then open it again.

**It does not work on the Play Store version.**
Install [Instagram 459.0.0.39.68 from APKMirror](https://www.apkmirror.com/apk/instagram/instagram-instagram/instagram-459-0-0-39-68-release/) instead.

**Still stuck?**
Ask on [Discord](https://discord.gg/4WQdnRy5pq) or in the [Telegram group](https://t.me/EclipseMods_Discussion).

---

## Community

- **Downloads:** [get.eclipsemods.com](https://get.eclipsemods.com/instaeclipse)
- **Announcements:** [Telegram channel](https://t.me/Eclipse_mods_a)
- **Questions and help:** [Telegram group](https://t.me/EclipseMods_Discussion)
- **Discord:** [join the server](https://discord.gg/4WQdnRy5pq) for help, bug reports and test builds

---

## Support the project

InstaEclipse is free, and every feature stays free. If it's useful to you, you can [**leave a tip on Ko-fi**](https://ko-fi.com/eclipsemodsdev). Tips pay for hosting and AI tools. AI helps us automate the work, reverse engineer apps in depth and build more advanced features.

| Tier | Price | What it means |
|---|---|---|
| **Supporter** | any tip | Your name on the Supporters page in the app, if you want |
| [**Gold Supporter**](https://ko-fi.com/eclipsemodsdev/tiers) | $25 a month | The same, higher up on the page |
| [**Project Picker**](https://ko-fi.com/eclipsemodsdev/tiers) | $100 a month | You choose the next project together with us, one request every 3 months. It stays free and public for everyone |

Each tier has its own role on our Discord. To get it, connect Discord to your Ko-fi account.

**Limits for Project Pickers.** Not possible: anything decided on the app's server, like paid plans. Not allowed: malware, spying, stealing accounts, spam, game cheats, or bank and payment apps.

---

## Contributors

<div align="center">

### Creator and owner

<a href="https://git.eclipsemods.com/ReSo7200"><img src="people/ReSo7200.webp" width="80" height="80" alt=""/><br/><b>ReSo7200</b></a>

<br/><br/>

### Everyone who has pitched in

<table>
<tr><td align="center" width="120"><a href="https://github.com/somilkhan"><img src="people/somilkhan.jpg" width="56" height="56" alt=""/><br/><sub>somilkhan</sub></a></td><td align="center" width="120"><a href="https://github.com/SysAdminDoc"><img src="people/SysAdminDoc.jpg" width="56" height="56" alt=""/><br/><sub>SysAdminDoc</sub></a></td><td align="center" width="120"><a href="https://github.com/swakwork"><img src="people/swakwork.jpg" width="56" height="56" alt=""/><br/><sub>swakwork</sub></a></td><td align="center" width="120"><a href="https://github.com/isma3iloiso"><img src="people/isma3iloiso.jpg" width="56" height="56" alt=""/><br/><sub>isma3iloiso</sub></a></td><td align="center" width="120"><a href="https://github.com/Placeholder6"><img src="people/Placeholder6.jpg" width="56" height="56" alt=""/><br/><sub>Placeholder6</sub></a></td><td align="center" width="120"><a href="https://github.com/frknkrc44"><img src="people/frknkrc44.jpg" width="56" height="56" alt=""/><br/><sub>frknkrc44</sub></a></td></tr>
<tr><td align="center" width="120"><a href="https://github.com/brianml31"><img src="people/brianml31.jpg" width="56" height="56" alt=""/><br/><sub>BrianML</sub></a></td><td align="center" width="120"><a href="https://github.com/silvzr"><img src="people/silvzr.jpg" width="56" height="56" alt=""/><br/><sub>silvzr</sub></a></td><td align="center" width="120"><a href="https://github.com/oct888"><img src="people/oct888.jpg" width="56" height="56" alt=""/><br/><sub>oct</sub></a></td><td align="center" width="120"><a href="https://github.com/halfmanbear"><img src="people/halfmanbear.jpg" width="56" height="56" alt=""/><br/><sub>HalfManBear</sub></a></td><td align="center" width="120"><a href="https://github.com/ar5to"><img src="people/ar5to.jpg" width="56" height="56" alt=""/><br/><sub>ar5to</sub></a></td><td align="center" width="120"><img src="assets/person.png" width="56" height="56" alt=""/><br/><sub>particle-box</sub></td></tr>
<tr><td align="center" width="120"><a href="https://t.me/rsr1337"><img src="assets/person.png" width="56" height="56" alt=""/><br/><sub>rsr</sub></a></td><td align="center" width="120"><a href="https://github.com/akifakif32"><img src="people/akifakif32.jpg" width="56" height="56" alt=""/><br/><sub>akifakif32</sub></a></td><td align="center" width="120"><a href="https://github.com/HackZy01"><img src="people/HackZy01.jpg" width="56" height="56" alt=""/><br/><sub>HackZy01</sub></a></td><td align="center" width="120"><a href="https://github.com/Xiddoc"><img src="people/Xiddoc.jpg" width="56" height="56" alt=""/><br/><sub>Xiddoc</sub></a></td><td align="center" width="120"><a href="https://github.com/GlitchDaBest"><img src="people/GlitchDaBest.jpg" width="56" height="56" alt=""/><br/><sub>GlitchDaBest</sub></a></td><td align="center" width="120"><a href="https://github.com/NicKz101"><img src="people/NicKz101.jpg" width="56" height="56" alt=""/><br/><sub>NicKz101</sub></a></td></tr>
<tr><td align="center" width="120"><a href="https://github.com/HcNguyen111"><img src="people/HcNguyen111.jpg" width="56" height="56" alt=""/><br/><sub>HcNguyen111</sub></a></td><td align="center" width="120"><a href="https://github.com/Lxchoooo"><img src="people/Lxchoooo.jpg" width="56" height="56" alt=""/><br/><sub>Lxchoooo</sub></a></td><td align="center" width="120"><a href="https://github.com/EscapeA"><img src="people/EscapeA.jpg" width="56" height="56" alt=""/><br/><sub>EscapeA</sub></a></td><td align="center" width="120"><a href="https://github.com/Figim"><img src="people/Figim.jpg" width="56" height="56" alt=""/><br/><sub>Figim</sub></a></td><td align="center" width="120"><a href="https://github.com/oka1da"><img src="people/oka1da.jpg" width="56" height="56" alt=""/><br/><sub>oka1da</sub></a></td><td align="center" width="120"><img src="assets/person.png" width="56" height="56" alt=""/><br/><sub>uurcan7</sub></td></tr>
<tr><td align="center" width="120"><a href="https://github.com/zarzet"><img src="people/zarzet.jpg" width="56" height="56" alt=""/><br/><sub>zarzet</sub></a></td><td align="center" width="120"><a href="https://github.com/xxOrdulu52xx"><img src="people/xxOrdulu52xx.jpg" width="56" height="56" alt=""/><br/><sub>xxOrdulu52xx</sub></a></td><td align="center" width="120"><a href="https://github.com/dpwbusr"><img src="people/dpwbusr.jpg" width="56" height="56" alt=""/><br/><sub>dpwbusr</sub></a></td><td align="center" width="120"><a href="https://github.com/d9k6s"><img src="people/d9k6s.jpg" width="56" height="56" alt=""/><br/><sub>d9k6s</sub></a></td><td align="center" width="120"><a href="https://github.com/izadiegizabal"><img src="people/izadiegizabal.jpg" width="56" height="56" alt=""/><br/><sub>izadiegizabal</sub></a></td><td align="center" width="120"><img src="assets/person.png" width="56" height="56" alt=""/><br/><sub>b4lol</sub></td></tr>
<tr><td align="center" width="120"><a href="https://github.com/DaUnknow1"><img src="people/DaUnknow1.jpg" width="56" height="56" alt=""/><br/><sub>DaUnknow1</sub></a></td><td align="center" width="120"><img src="assets/person.png" width="56" height="56" alt=""/><br/><sub>Luka Gejak</sub></td></tr>
</table>

<br/>

**Thank you** to b4lol for the extras, security and performance work in this release, to [izadiegizabal](https://github.com/izadiegizabal) for own story downloads, and to everyone who translated InstaEclipse into their language.

</div>

---

## Built with

- [JingMatrix/Vector](https://github.com/JingMatrix/Vector), the Xposed framework it runs on
- [JingMatrix/LSPatch](https://github.com/JingMatrix/LSPatch), for phones without root
- [LuckyPray/DexKit](https://github.com/LuckyPray/DexKit), which finds Instagram's code at runtime

---

## Contributing

Pull requests, bug reports, ideas and translations are all welcome.

- Found a bug or have an idea? Open an issue in this repository's Issues tab, or tell us in the [Telegram group](https://t.me/EclipseMods_Discussion)
- Want to build something? Fork the repo and open a pull request

---

<div align="center">
  <sub>Made with care by the InstaEclipse community.</sub><br/>
  <sub>Not affiliated with Meta or Instagram. See the <a href="DISCLAIMER.md">Disclaimer</a>.</sub>
</div>
