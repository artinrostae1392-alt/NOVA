# NOVA Messenger

NOVA is an Android-first messaging project. This repository currently contains the initial Android application shell and automated debug APK build.

## Current status
- Native Android app using Kotlin and Jetpack Compose
- Initial Chats / Contacts / Settings navigation
- Light and dark appearance toggle
- GitHub Actions workflow for building a debug APK

## Not implemented yet
Authentication, SMS OTP, server API, WebSocket messaging, media uploads, push notifications, groups, channels, and end-to-end encryption are not implemented in this initial scaffold. The welcome screen is intentionally honest about this.

## Build
Open this project in Android Studio, or run the Gradle assembleDebug task with JDK 17 and Android SDK 35 installed. GitHub Actions builds the APK on pushes to main and on manual workflow dispatch.

## Planned architecture
- Android: Kotlin + Jetpack Compose
- Realtime: WebSocket
- Database: PostgreSQL on the host device for the first self-hosted deployment
- Public reachability: secure tunnel / relay where the ISP uses CGNAT
- Secrets: never commit OTP provider credentials, signing keys, or production secrets.
