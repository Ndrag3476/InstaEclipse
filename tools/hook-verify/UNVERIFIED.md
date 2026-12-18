# Intentionally unverified installs

These installs in `Xposed/Module.java` run outside the skip-gated one-line
install form that the hook-verify Runner exercises offline. The Runner does
not cover them; a green hook-verify run says nothing about these paths.
Line numbers are against the current `Module.java` (after the installer
isolation diff).

| # | Install | `Module.java` line |
|---|---|---|
| 1 | `CrashReporter.install(...)` bootstrap | 126 |
| 2 | `Application.attach` bootstrap hook (`findAndHookMethod("android.app.Application", ..., "attach", ...)`) | 189 |
| 3 | `DeviceSpoofHook.apply(...)` / `syncOverrides(...)` (inside the attach bootstrap) | 201-202 |
| 4 | `CurrentConversation.install(...)` | 350 |
| 5 | `ConversationMenuHook.install()` | 356 |

Why they are listed separately: each of these is deliberately not a
skip-gated install (no `skip("...")` guard in the parsable one-line form),
so the Runner's step list cannot attach/exercise them offline. They are
covered only by device/runtime evidence, not by hook-verify.
