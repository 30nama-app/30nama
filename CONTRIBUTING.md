# Helping with 30nama

Thank you. Bug reports from real devices help the most, above all from LG TVs and Android.

## Report a problem or an idea

[Open an issue](https://github.com/30nama-app/30nama/issues/new/choose). Issues are public, so leave out passwords, emails, device IDs and network addresses. Security problems go through [SECURITY.md](SECURITY.md) instead.

## Change the code

1. For anything big, open an issue first, so nobody works for nothing.
2. Fork the repository and make a branch.
3. Read [AGENTS.md](AGENTS.md). It says which folder holds which app, and what must never change, such as app IDs and storage names. It is for people as much as for AI agents.
4. Make the change in every app it belongs to. The Android phone app follows the iPhone app, and all TVs share the screens in `tizen-app/`.
5. Run the checks:

   ```sh
   npm install --no-save playwright@1.56.1
   npm test
   ```

   They use Google Chrome. Set `CHROME_PATH` if it is not in the usual place on a Mac.
6. Open a pull request, and say what you did and did not try on a device.

`main` is protected. Every change goes through a pull request, and the checks must pass.

## Please do not send

- Films, series, or links to them.
- Ways around 30nama's sign-in, subscription or limits.
- Accounts, passwords, tokens or signing files.
- Built apps. The files on the releases page are made from the code here.

By sending a change you agree that it is shared under the [MIT licence](LICENSE).
Please follow the [code of conduct](CODE_OF_CONDUCT.md).
