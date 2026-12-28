# 30nama for LG TVs

The Samsung TV screens in [`tizen-app/`](../tizen-app/), packed for LG webOS 5 and later. To install it, see [docs/INSTALL-LG.md](../docs/INSTALL-LG.md).

```sh
./lg-app/build.sh
```

This makes `dist/30nama-lg.ipk`. It needs Node.js 20 or later and downloads LG's packaging tool.

| File | Purpose |
| --- | --- |
| `host/before.js` | Stands in for the Samsung parts: requests, app controls and the player |
| `host/after.js` | LG's pointer remote, keyboard and Home button |
| `service/` | The helper on the TV: requests the browser is not allowed to make, and the trailer page |
| `build.sh` | Copies the screens, swaps the Samsung lines and packs the app |

- Keep the app ID `app.nama30.lg`. Another ID is a new app without the user's login. The helper's ID must start with it.
- The version comes from `package.json`.
- Write for Chromium 68 and Node 8. That is what a 2020 TV has.
