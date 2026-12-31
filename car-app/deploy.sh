#!/usr/bin/env bash
# Build the car site, look for keys and personal details in it, and upload it to Firebase Hosting.
# The project is read from private/car.env (CAR_PROJECT=...), which never goes into git. Firebase only stores these files: no database, no login, no code.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"
PROJECT="$(sed -n 's/^CAR_PROJECT=//p' private/car.env 2>/dev/null || true)"
[[ "$PROJECT" =~ ^[a-z][a-z0-9-]{5,29}$ ]] || { echo 'Write CAR_PROJECT=your-firebase-project in private/car.env first.' >&2; exit 1; }
./car-app/build.sh
./check-private.sh dist/car # stops here when it finds something
firebase deploy --only hosting --project "$PROJECT" --config dist/car/firebase.json --non-interactive
