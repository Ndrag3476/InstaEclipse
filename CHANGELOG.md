# Changelog

## 1.0.0 (versionCode 102), for Instagram 459.0.0.39.68

The first stable release. It installs over 0.8.3 and keeps your settings.

### Before you update
- With root you need **Vector 2.2 or newer**. Frameworks that only support the classic Xposed API stay on 0.8.3-L.
- Without root, patch Instagram once more after updating the app. It installs over your patched Instagram. Until then, downloads and settings sync are paused in it.
- Get Instagram from APKMirror, not the Play Store.

### New
- **A new look** for the app and the menu inside Instagram: one rose theme, light and dark, with search in both.
- **Set up InstaEclipse**: looks at your phone and shows the way that fits it, with Vector, Shizuku or neither.
- **Patching the Instagram on your phone**, without downloading anything. If something goes wrong, the app says why and what to do next.
- **Your own signing key** for the patched Instagram, made on your phone. Back it up with a password, so you can always update.
- **Not supported on your Instagram version?** The switch is greyed out and says so, instead of doing nothing.
- **Media Center**: everything InstaEclipse downloaded in one place, with who posted it and when, albums kept together, and failed downloads you can try again. Open it in the app or from Instagram.
- **Analyzer**: your followers and following over time, who's new, who left and who doesn't follow back, with a 14-day chart. It only notes what Instagram already shows you, and it stays on your phone.
- **Instants history**: keep the Instants you open and look back at them later. One switch, under Downloads.
- **Restart without root**: the app restarts Instagram through InstaEclipse itself, like 0.8.3. The app has no root code at all now.
- **New labels go away** once you've seen the feature, in the app and in Instagram.
- **Focus schedule**: pick days and times when only messages work. You can't change it while it runs.
- **Reels limit**: Reels close after a number of Reels, a number of minutes, or whichever comes first. They open again after a break you set.
- **Edge to edge**: Instagram uses the whole screen, also behind the clock and the navigation buttons. Off by default, under Appearance.
- **Support page**: Ko-fi, and the names of people who tipped or support monthly and want to be named.
- **Every text in 18 languages**: the new screens are translated too, not only English.
- **Clearer logs**: versions and features that could not start at the top. Share sends the whole log as a file.
- **Fixes without reinstalling**: small updates can arrive when Instagram starts. You can switch this off under App & account.
- The menu in Instagram says which Instagram version InstaEclipse was tested with. So does About in the app. Small updates bring their own answer.
- Choosing an Instagram file only shows app files (.apk, .apkm, .apks, .xapk and zip), not pictures or PDFs, and starts in Download.
- Two Instagrams on one phone: the app shows the settings of the one you picked on Home, not a mix of both.
- The lists of contributors and supporters can be updated without a new app version. Contributors can link their git, GitHub, Telegram and Discord.

### Better on Instagram 459
- Video autoplay off and the Reels clean-up work again.
- Reel downloads, media info and comment search find their post again.
- Edited like and comment counts show at once and stay after a restart.
- Copying a comment or caption gives the original text, also after "See translation".
- Unsent messages stay in the chat with an "Unsent" label, also those unsent while you were offline. Short ones are in the history too.
- "Unsend multiple" works in the new chat screen.
- Meta AI is also gone from the post menu and the inbox search box.
- The menu and the buttons also work in cloned Instagrams, such as a second Instagram with another package name.
- A download never replaces a file that is already there.
- InstaEclipse rows in the reel menu look like Instagram's own, not red.
- A profile picture chosen in the app reaches Instagram and is part of the settings backup.
- "Restart app" in Instagram's menu opens Instagram again, instead of leaving you on the home screen.
- The glass navigation bar floats over the page right from the first screen.
- Restart Instagram under Root restarts the Instagram you picked on Home.
- "Jump to first message" works in the new chat screen.
- The InstaEclipse button also shows in a chat you opened from a link.
- A chat export says which media could not be saved, instead of leaving them out.
- Changing the Call Blocker no longer crashes when the settings aren't loaded yet.
- Importing a Developer Options file works on every Android version from 9.

### Safer
- Names, chat titles and ids are kept out of the log, so it is safer to share. Still look through it first.
- The patcher refuses a file made to fill your storage.
- Another app can't pose as InstaEclipse to read or change your settings.
- Restarting Instagram no longer resets the wait after wrong passcodes.
- The raw crash file, which can hold private data, is only saved when you allow it, for one report at a time.
- The patcher checks that every part of the Instagram you picked was made by Meta.

## 0.8.3

Earlier versions were announced in the [Telegram channel](https://t.me/Eclipse_mods_a).
