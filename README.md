# PinDrop

**A Pinterest media downloader for Android.**

PinDrop lets you download supported Pinterest images and videos from a link and manage everything you've saved in one place. It is built with Kotlin and Jetpack Compose.

> PinDrop is an independent third-party project and is not affiliated with Pinterest, Inc. See the [Disclaimer](#disclaimer).

---

## Table of Contents

- [Features](#features)
- [Installation](#installation)
- [Usage](#usage)
- [Permissions](#permissions)
- [Building from Source](#building-from-source)
- [Tech Stack](#tech-stack)
- [Project Structure](#project-structure)
- [Contributing](#contributing)
- [Privacy and Security](#privacy-and-security)
- [Disclaimer](#disclaimer)
- [License](#license)

---

## Features

- **Pinterest downloads**: paste a Pinterest link and download the supported media.
- **Download management**: view history and track active or completed downloads.
- **Saved files**: browse downloaded images and videos inside the app.
- **Sharing**: send saved media to other apps.
- **File management**: delete files you no longer need.
- **Background downloads**: downloads continue through an Android foreground service.
- **Modern UI**: built entirely with Jetpack Compose.

<!-- Add screenshots here, for example:
![Home](docs/screenshots/home.png)
-->

## Installation

### Option 1: Download the APK

1. Open the [Releases](https://github.com/DevQissy/PinDrop/releases) page.
2. Download the latest APK.
3. Open it on your Android device.
4. If prompted, allow your browser or file manager to install apps from that source.
5. Follow the on-screen installation steps.

> PinDrop may not be available on Google Play. Only install APKs from sources you trust, and verify the file's origin before installing.

### Option 2: Build it yourself

See [Building from Source](#building-from-source).

## Usage

1. Copy the link of a Pinterest pin you are allowed to download.
2. Open PinDrop and paste the link.
3. Start the download and wait for processing to finish.
4. Find your media in the **Files** section.
5. Review past and ongoing downloads in the **Downloads** section.

Results depend on the content, its availability, and the formats PinDrop currently supports.

## Permissions

Depending on your Android version and the features you use, PinDrop may ask for:

| Permission area | Why it's needed |
| --- | --- |
| Notifications | Show download progress |
| Background operation / battery optimization | Keep downloads running in the background |
| Media access | Browse, share, or delete saved files |

Grant only what you need for the features you use.

## Building from Source

**Requirements**

- Android Studio (recent stable version)
- A JDK compatible with the project's Gradle configuration
- Android SDK installed through Android Studio

**Steps**

```bash
git clone https://github.com/DevQissy/PinDrop.git
cd PinDrop
./gradlew assembleDebug
```

On Windows use `gradlew.bat assembleDebug`.

The debug APK is generated under `app/build/outputs/apk/debug/`.

You can also open the project in Android Studio, let Gradle sync, and run the `app` configuration on a device or emulator.

## Tech Stack

- Kotlin
- Jetpack Compose
- Android foreground service for background downloads
- Gradle (Kotlin DSL)

## Project Structure

```
PinDrop/
├── app/                      # Android application module
├── gradle/                   # Gradle wrapper and version configuration
├── build.gradle.kts          # Root build script
├── settings.gradle.kts       # Project settings
├── gradle.properties         # Gradle properties
├── LICENSE                   # Project license
└── THIRD_PARTY_NOTICES.md    # Licenses of third-party components
```

## Contributing

Issues and pull requests are welcome.

1. Fork the repository.
2. Create a branch: `git checkout -b feature/your-feature`.
3. Commit your changes with clear messages.
4. Push the branch and open a pull request describing what you changed and why.

For bugs, please include your Android version, device model, and steps to reproduce.

## Privacy and Security

- Review the source code and permissions before installing.
- Avoid entering sensitive credentials into unofficial apps unless you have verified how they are handled.
- To report a security concern, open an issue on this repository or contact the maintainer through GitHub.

## Disclaimer

PinDrop is an independent third-party application. It is **not affiliated with, endorsed by, sponsored by, or officially connected to Pinterest, Inc.** Pinterest is a trademark of Pinterest, Inc.

You are responsible for making sure your use of PinDrop complies with applicable laws, Pinterest's terms and policies, and the rights of content creators. Download only content you own, have permission to download, or are legally entitled to save. Downloading content does not grant ownership or redistribution rights. PinDrop must not be used to infringe copyright, bypass access restrictions, or misuse private content.

This project is provided "AS IS", without warranty of any kind, to the extent permitted by applicable law. The maintainer is not responsible for misuse of the application or violations of third-party rights.

## License

The original PinDrop code is provided under the terms in [LICENSE](LICENSE). Third-party components remain under their own licenses, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
