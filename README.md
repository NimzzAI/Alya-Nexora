<h1 align="center">
  <img width="130" height="130" alt="Alya Nexora" src="./documents/alyanexora.png" />
  <br />Alya Nexora
</h1>

<p align="center"><strong>Alya Nexora</strong> is a native Android chat app built with <strong>Kotlin</strong>, <strong>Jetpack Compose</strong> and <strong>Material 3</strong>, with a light-blue interface.</p>

> [!IMPORTANT]
> Early development. The app starts from the Monogram Telegram client UI and now talks to the Alya Nexora server in `server/` (email OTP and Google sign-in). Media, editing, deleting, search and push notifications are not implemented yet.

Developer: Nimzz

## Server

The backend lives in [`server/`](./server): Go, Postgres, email OTP and Google sign-in, chats over REST and SSE. See [server/README.md](./server/README.md).

The Android client for that backend is the [`network/alya`](./network/alya) module (`AlyaApi` and `AlyaClient`, an implementation of `MtprotoClient`), wired into the app through `AlyaClients`.

## Based on Monogram

Alya Nexora is derived from [Monogram](https://github.com/monogram-android/monogram) and uses the [mono-rs](https://github.com/monogram-android/mono-rs) MTProto library. Both are released under GPLv3, and so is this project. See [LICENSE](./LICENSE).

## Build from source

Requirements: JDK 17, Android SDK Platform 37, Android NDK (CI uses r28c), Rust 1.98+, Git, and the Android Rust targets with cargo-ndk:

```console
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
```

Clone with submodules:

```console
git clone --recurse-submodules https://github.com/NimzzAI/Alya-Nexora.git
cd Alya-Nexora
git submodule update --init --recursive
```

Copy `local.properties.example` to `local.properties` and set `sdk.dir`, `API_BASE_URL` (the server from `server/`, `http://10.0.2.2:8080` reaches the host from the Android emulator; use https for anything else) and `GOOGLE_WEB_CLIENT_ID` (Web OAuth client ID, leave empty to hide the Google button). Keep `local.properties` and signing keys untracked.

```console
./gradlew :app:assembleDebug
./gradlew :app:installDebug
./gradlew :app:assembleRelease
```

Push notifications are optional: place `app/google-services.json` for FCM, or configure a UnifiedPush distributor on the device.

## License

GPL-3.0-only.
