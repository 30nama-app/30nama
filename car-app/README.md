# 30nama in a car's browser

A website with the TV app's screens and controls for a finger, made for the browser of a car such as a Tesla. You put it on your own free Firebase project.

## Put it online

You need Node.js 20 and a Google account.

1. Create a project at [console.firebase.google.com](https://console.firebase.google.com). Leave Analytics off. Nothing else in it is needed.
2. Install the tool and sign in: `npm install -g firebase-tools`, then `firebase login`.
3. Write the project's ID in `private/car.env`, a file that git ignores:

   ```sh
   CAR_PROJECT=your-project-id
   ```

4. Write values that must never go online, such as your name and email, in `private/never-publish.txt`, one on each line.
5. Run `./car-app/deploy.sh`. It builds the site, looks for keys and those values in it, and uploads it.

The address is `https://your-project-id.web.app`. Run step 5 again after a change.

Firebase makes a browser key by itself and shows it at `/__/firebase/init.json`. The site does not use it. You can delete it in the Google Cloud console under **APIs & Services → Credentials**.

## In the car

1. Open the address in the car's browser and save it as a favorite.
2. Scan the code with your phone and confirm on 30nama's own page. The login stays in that browser until you clear its data or sign out.
3. Swipe to move, tap to choose. During a film, tap the picture for the controls.

Films play only while the car is parked.

## What it does not have

AI, trailers, lists by streaming service, and titles that exist only as MKV files. It keeps its own history of episodes, except for what 30nama itself remembers.

[ARCHITECTURE.md](../ARCHITECTURE.md#car-browser-site) explains how it is kept safe.
