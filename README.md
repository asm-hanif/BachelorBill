# BachelorBill

Offline-first mess manager: meals, market cost, fixed bills, notice board. Every phone keeps the full
data in its own app storage and syncs with the others over Bluetooth (Google Nearby Connections),
plus an optional internet relay.

## Build
Open in Android Studio, let Gradle sync, run on two or more real phones (Bluetooth sync does not work on emulators).
Needs Google Play services on the phones (Nearby + QR scanner).

## How the money is calculated (all integer paisa, no floating point)
- billed meals = max(meals eaten, minimum) per active member (minimum = member override, else group default)
- per-meal rate = market cost / billed meals; member meal cost = their billed meals x rate, split with the
  largest-remainder method so the parts add up to exactly the market cost
- each fixed cost (rent, cook, gas, ...) is split equally between active members, same exact method
- bill = meal cost + fixed share; balance = deposits + market paid from own pocket - bill
- Group setting "rate uses billed meals" off: rate = market / meals actually eaten (minimums then collect a surplus)

## Sync design
Every change is an immutable op in a per-group log (ops.jsonl in app-private storage). State is rebuilt by
folding the ops in hybrid-logical-clock order, enforcing permissions (admin-only things, own-meal edits...),
so all phones converge to the same result in any order. Phones swap tiny version vectors, send the missing
ops, then push each new change instantly and forward it onward. Messages are AES-256-GCM encrypted with a key
derived from the join code, so only people with the code can read or write group data.

## Optional internet relay
`cd relay && npm install && npm start`, put it behind TLS, and enter `wss://your-host` in Group > Sync.
The relay only forwards encrypted messages and stores nothing.

## Tests
`./gradlew testDebugUnitTest` runs the billing, permission, convergence and crypto tests.
