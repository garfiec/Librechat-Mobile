# core:notifications

System notifications and in-app snackbars for replies the user wasn't watching and for scheduled
chats' runs, the permission flow, and the watchers that notice them.

## Rules
- **Every announcement goes through `ReplyNotifications.announce`**, which applies `deliveryOf`'s
  account, open-chat and foreground rules. Don't post to `PlatformNotifier` directly.
- **The reply watcher reads only `GET /chat/active`, never `/chat/status`**: on servers with the legacy
  parked-steer store a status read of an ended run deletes the user's parked steers.
- **Schedule checks are armed only from the server's `nextRunAt`**, never a time computed with
  `ScheduleCadenceRules`: the server applies timezone and cadence, and a local one drifts.
- **A notification's link carries its account** (`AppNotification.link` and the builders beside it),
  and `:shared`'s `placeDeepLink` drops it under any other account. A snackbar's Open follows the same
  link. Keep them and their branches of `DeepLinks.resolve` in step.
- **Nothing asks for permission at launch.** A feature offers it at its moment through
  `NotificationAsk` (one answer per `NotificationAskTrigger`, stored by `key`: never rename one).
- **Strings resolve outside composition.** Android sets the process locale from the stored app
  language before building them (`applyAppLanguage`, `AndroidNotifier.kt`); a notification string never
  comes from a composable.
- **Android has one channel per kind, created by the code that posts to it** (`ensureChannel` before
  each post). Don't create a channel nothing posts to: it shows as a dead switch in system settings.
- **Android watches with plain WorkManager jobs, no exact alarm.** The one foreground service is
  `LiveReplyService` (`dataSync`, Android 16+ only): it holds a reply the user left streaming under a
  promoted Live Update while `LiveReplies.current` is set. Start it only through `LiveReplies.begin`
  as the app leaves the foreground (`ON_STOP`, not `ON_PAUSE`); the reply watcher still announces the
  reply, so a refused start or a timeout loses nothing.
