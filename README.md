# BachelorBill
<<<<<<< HEAD
Daily expense tracker application for shared flats.
=======

Mess manager: meals, market cost, fixed bills, deposits, notice board. Each phone keeps the full data in its
own app storage (works offline) and syncs in real time through Firebase (Authentication + Cloud Firestore).

## One-time Firebase setup (required)
1. Firebase Console → **Authentication → Sign-in method** → enable **Email/Password**.
2. **Firestore Database** → create a database (production mode).
3. **Firestore Database → Rules** → paste the contents of `firestore.rules` → **Publish**
   (or `firebase deploy --only firestore:rules`). Without these rules, join requests and all other changes
   are rejected by the server and the Group tab shows "Cloud access was denied".
4. Keep `app/google-services.json` for your project; restrict its API key to the app's package name + SHA-1 in Google Cloud Console.

## Build
Open in Android Studio, let Gradle sync, run on two or more phones (Android 8.0+, Google Play services for the QR scanner).

## How joining works
1. The admin shows the join code / QR (Group tab). Anyone with the code can read the group's *sealed* data, nothing else.
2. The new person scans / types the code. The app downloads the group, then sends a **join request** under their name.
   Someone who already belongs to the group with the same account is reconnected automatically (reinstall / new phone).
3. Admins get a notification and a badge on the Group tab, and approve or decline. The person is notified of the answer.
4. Members can rename themselves or leave; admins can switch members off/on, set minimum meals, promote co-admins.

## Security model
- Every member is bound to the Firebase uid that created it. The server rules force each op's `u` field to equal the
  writer's uid and make ops create-only, and the merge logic only accepts an op as "made by member X" if its uid matches X.
  So nobody can approve themselves, act as an admin, or edit another member's data.
- Every op is AES-256-GCM sealed with a key derived from the join code before it reaches Firestore.
- Names are unique; the creator can never lose admin; there is always at least one admin.

## Sync design
Every change is an immutable op in a per-group log (`ops.jsonl` in app-private storage, Firestore
`groups_v2/{groupId}/ops/{origin}_{seq}`). State is rebuilt by folding ops in hybrid-logical-clock order, so all
phones converge to the same result in any order. Local changes are uploaded immediately (Firestore queues them on
disk while offline) and anything missing in the cloud is re-uploaded on the next connection.

## Background alerts
With "Keep syncing in background" on, a foreground service keeps the listeners alive so join requests and notices
arrive as notifications. Android 15 limits such services to 6 hours per day while the app is closed; opening the app restarts it.
(For guaranteed delivery at any time you would add Firebase Cloud Messaging with a Cloud Function.)

## Money calculation (all integer paisa, no floating point)
- billed meals = max(meals eaten, minimum) per active member (minimum = member override, else group default)
- per-meal rate = market cost / billed meals; member meal cost = billed meals x rate, split with the largest-remainder
  method so the parts add up to exactly the market cost
- each fixed cost is split equally between active members (or by custom amounts), same exact method
- bill = meal cost + fixed share; balance = deposits + market paid from own pocket - bill
- Setting "rate uses billed meals" off: rate = market / meals actually eaten (minimums then collect a surplus)

## Tests
`./gradlew testDebugUnitTest` runs the billing, permission, identity/join, convergence and crypto tests.
>>>>>>> bf1eb41 (Fix join requests and sync: server-enforced identity, sealed ops, reliable Firestore listeners, notifications; remove Bluetooth/relay)
