# 30nama for Samsung TV

Plain JavaScript, CSS and HTML, with no build step. To install it, see the [TV guide](../docs/INSTALL-TV.md).

The files are explained in [ARCHITECTURE.md](../ARCHITECTURE.md#tv-app).

The [Android TV app](../ARCHITECTURE.md#android-apps) and the [LG app](../lg-app/) show these same screens, so a change here reaches all three.

Preview on a computer at <http://127.0.0.1:8080>:

```sh
node tizen-app/tools/devserver.js 8080
```

Build the unsigned TV file with `./package.sh`. The tools and test data here are left out of it.
