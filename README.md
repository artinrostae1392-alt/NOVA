# NOVA Messenger

Android-first Kotlin + Jetpack Compose messaging client.

## Included in this preview
- Account registration and login against NOVA-SERVER
- Direct messages, groups and public channels
- Group owner and server owner badges
- Channel subscriber discussion rooms
- Image, video and audio attachment upload (10 MB per file) with authenticated download/open
- Large emoji sticker cards
- Automatic foreground refresh while a conversation is open (about every 1.4 seconds; not WebSocket)
- Configurable server URL
- In-app update check and Android package installer handoff

## Build
GitHub Actions builds a debug APK on pushes to main.

## Important limitations
This is still a prototype. It does not provide zero-latency delivery, end-to-end encryption, voice recording inside the app, push notifications, calls, or WebSocket transport. Audio can be sent by choosing an audio file from the device. Attachments are limited to 10 MB in this preview.

The client can connect to any configured NOVA server URL, but that does not make a phone-hosted server globally reachable by itself. Worldwide access requires a public relay/tunnel or publicly reachable host, HTTPS/TLS, domain configuration, and hardened server operations. Do not expose the current HTTP port directly to the public internet.

For reliable in-app upgrades, every future NOVA APK must be signed with the same private signing key as the installed app. Configure a protected release-signing key in CI before distributing production updates; debug APK signatures are not a production update strategy.
