# Reference: NewBlackbox

Ground-level study of an app-virtualization container. **Read-only reference — never
built, never committed, never linked into VApp.**

| | |
|---|---|
| Repo | https://github.com/ALEX5402/NewBlackbox |
| Pinned commit | `89b59836c66f173756a4ae258cf379a957649820` |
| Commit date | 2026-07-19 |
| Licence | Apache-2.0 |

## Getting the reference locally

```sh
git clone https://github.com/ALEX5402/NewBlackbox .ref/NewBlackbox
git -C .ref/NewBlackbox checkout 89b59836c66f173756a4ae258cf379a957649820
```

`.ref/` is gitignored. Nothing outside `.ref/` may `import top.niunaijun.*`.

## What we take

| Area | Decision |
|---|---|
| `app/src/main/res/**` | Copied **byte-for-byte** — the UI must be pixel-identical. |
| `app/libs/*.aar` | Copied **byte-identical** (StateView 3.0.6, catloading, floatingview). |
| `:app` view layer (50 Kotlin files, ~4.4k LOC) | Ported via `tools/port_ui.py`; only `package`/`import` lines change. |
| `app/src/main/res/values/themes.xml` | Verbatim (`Theme.BlackBox`, `WelcomeTheme`, `ToolBarColorStyle`). |

## What we do NOT take

`Bcore/` — ~501 Java files, AIDL definitions under `src/main/aidl/android/**`, and the
native hooking layer (`src/main/cpp/Dobby`, `JniHook`, `xdl`). VApp's engine
(`com.vapp.core`) is implemented independently.

Explicitly excluded third-party pieces seen in the reference:

- `me.weishu:free_reflection` — replaced by our own hidden-API exemption
  (`com.vapp.core.util.HiddenApiBypass`).
- `com.gitee.cbfg5210:RVAdapter` — replaced by a small in-house RecyclerView adapter base.
- `com.github.nukc.stateview:kotlin` — the prebuilt AAR is vendored instead.

## Architecture notes worth remembering

- Guest processes are declared as a pool `:p0 … :pN` in the **library** manifest; the host
  process stays clean. Each guest runs `:p<slot>`.
- Stub components (`ProxyActivity`, `TransparentProxyActivity`, `ProxyService`,
  `ProxyContentProvider`, `ProxyBroadcastReceiver`, `ProxyPendingActivity`,
  `ProxyJobService`, `ProxyVpnService`) are declared in the library manifest and reused by
  every guest through a slot table.
- The reference sets `targetSdkVersion 28` for the **application**. We keep the host at 35
  and reproduce the behaviours it needs explicitly — see `docs/ARCHITECTURE.md`.
