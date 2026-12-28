# Install on a Samsung TV

Works on Tizen 6.0 or later (2021 models and newer). You need a computer on the same network, and a free Samsung account.

## 1. Find the computer's network address

- Mac: System Settings → Wi-Fi → Details → TCP/IP
- Windows: Settings → Network & internet → your connection → IPv4 address

It looks like `192.168.1.20`.

## 2. Turn on Developer Mode on the TV

1. Open **Home → Apps**. If the next step does nothing, open **App Settings** (the gear) first.
2. Press the remote's `123` button and choose `1`, `2`, `3`, `4`, `5`. On newer models, then choose **Done**.
3. Turn Developer Mode **on**, enter the computer's address from step 1, and choose OK.
4. Hold the power button until the Samsung logo appears, so the TV fully restarts.

## 3. Install the app

1. Download the TV file: [30nama-tv.wgt](https://github.com/30nama-app/30nama/releases/latest/download/30nama-tv.wgt).
2. Download [Apps2Samsung](https://github.com/Apps2Samsung/Apps2Samsung/releases/latest) for your computer and open it.
3. Choose your TV. If it is not listed, enter the TV's address (TV Settings → Network → Network Status → IP Settings).
4. Choose the custom WGT option, pick `30nama-tv.wgt` and press Install.
5. Sign in to Samsung in the browser if asked. This creates the signing certificate.

**Keep that certificate.** It stays in the Apps2Samsung folder on your computer, and updates need the same one.

### With the command line

Apps2Samsung also has a command-line version on the same release page:

```sh
apps2samsung-cli scan
apps2samsung-cli tv TV_ADDRESS
apps2samsung-cli install 30nama-tv.wgt --tv TV_ADDRESS --samsung-cert --launch
```

## 4. Sign in to 30nama

Scan the QR code on the TV with your phone and sign in to your 30nama account.

## Update

Leave 30nama so the TV shows Home, then install the newer file over the old one, from the same computer. Your login and history stay. Do not remove the old app first.

## Errors

| What you see | What to do |
| --- | --- |
| The TV is not found | Check that both are on the same network, that Developer Mode shows the computer's current address, and restart the TV. |
| Progress stops part-way | Wait a minute, then check whether the new version is already there. It often is. |
| The TV refuses the signature on an update | Use the computer that did the first install, or restore its Apps2Samsung certificate backup. Do not remove the app. |
| HTTP 403 instead of a QR code | 30nama is refusing the connection. Try again later, or without a VPN. |
