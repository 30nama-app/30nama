# Install on an LG TV

For LG smart TVs from 2020 or later (webOS 5 and newer), such as the CX and C1. You need a computer on the same network and a free LG account.

> The LG app is new. It follows LG's rules for the 2020 and 2021 models, but nobody has reported back from a real TV yet. If something does not work, please open an issue with your TV's model.

## 1. Turn on Developer Mode on the TV

1. Create a free account at [webostv.developer.lge.com](https://webostv.developer.lge.com/). Your normal LG account works too, after you sign in there once.
2. On the TV, open **Apps** (the LG store), search for **Developer Mode** and install it.
3. Open it and sign in with that account.
4. Turn **Dev Mode Status** on. The TV restarts.
5. Open Developer Mode again and turn **Key Server** on. Keep this screen open: it shows the TV's IP address and a six-letter passphrase.

## 2. Install the app

1. On the computer, download the app: [30nama-lg.ipk](https://github.com/30nama-app/30nama/releases/latest/download/30nama-lg.ipk).
2. Download [webOS Dev Manager](https://github.com/webosbrew/dev-manager-desktop/releases/latest) for Windows, Mac or Linux and open it.
3. Add your TV: choose Developer Mode, then enter the TV's IP address and the passphrase, with the same capital letters.
4. Open **Apps**, choose **Install**, and pick `30nama-lg.ipk`.
5. Open 30nama on the TV, scan the QR code with your phone, and sign in to your 30nama account.

## 3. Keep it working

**LG removes the app when Developer Mode runs out.** The Developer Mode app shows the time that is left, often about 1000 hours (six weeks).

- Open **Developer Mode** on the TV about once a month and choose **EXTEND**. That starts the time again.
- Do this before it runs out. Afterwards you have to turn Developer Mode on, install and sign in again.
- Keep the TV online. LG also turns Developer Mode off after ten restarts without internet.

## Update

Install the newer file over the old one, as in step 2. Do not remove the old app first. Your login and history stay.

## With the command line

LG's own tool does the same. It needs [Node.js](https://nodejs.org) 20 or later:

```sh
npm install -g @webos-tools/cli
ares-setup-device -a lgtv -i "username=prisoner" -i "host=TV_ADDRESS" -i "port=9922"
ares-novacom --getkey -d lgtv
ares-install -d lgtv 30nama-lg.ipk
ares-launch -d lgtv app.nama30.lg
```

The third line asks for the passphrase on the TV's Developer Mode screen.

## Errors

| What you see | What to do |
| --- | --- |
| The TV is not found | Check that both are on the same network, that Dev Mode Status and Key Server are on, and that the address is still the same. |
| The passphrase is refused | Type it with the same capital and small letters. It changes when Developer Mode is turned on again. |
| 30nama is gone from the TV | Developer Mode ran out. Do steps 1 and 2 again. |
| HTTP 403 instead of a QR code | 30nama is refusing the connection. Try again later, or without a VPN. |
| A film does not play | Press Up while it is loading or playing, open the player choice and try the other player, or choose another quality. |
| A film has no sound | Its sound may be DTS, which these TVs cannot play. Choose another version under quality. |
