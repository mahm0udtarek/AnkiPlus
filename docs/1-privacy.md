---
title: CardPlus Privacy Policy
---

# CardPlus Privacy Policy

App: CardPlus (`com.mahmoudtarek.cardplus`)
Developer: Mahmoud Tarek
Last updated: 2026-12-06

CardPlus is an unofficial, modified version of the open-source AnkiDroid flashcard app. It is not affiliated with, endorsed by or sponsored by AnkiDroid, Anki or Ankitects Pty Ltd. Source code: https://github.com/mahm0udtarek/AnkiPlus

## Summary

- Your decks, cards, notes, media and review history are stored on your device.
- CardPlus has no user accounts of its own and no developer-run servers. The developer does not receive your data.
- Data leaves your device only when you use an optional feature described below: AnkiWeb sync, AI card generation, or crash and usage reports.

## Data stored on your device

- Your collection (decks, notes, cards, review history, settings) and media files.
- Quiz data created in the app, and your daily goal and app preferences.
- AI settings, including any API key you type in. The key is stored on the device only.

You can delete all of this by clearing the app's storage or uninstalling the app.

## Optional: AnkiWeb sync

If you sign in to AnkiWeb, CardPlus sends your collection and media to AnkiWeb and downloads them from it. AnkiWeb is a third-party service operated independently by Ankitects Pty Ltd. Its terms and privacy policy apply to data you sync there: https://ankiweb.net/account/privacy

CardPlus does not receive your AnkiWeb username or password. They are sent only to AnkiWeb (or to a custom sync server if you configure one).

## Optional: AI card and quiz generator

When you choose a PDF, Markdown or text file and ask the generator to create cards or quizzes, CardPlus sends the text extracted from that file, plus your generation options, to the AI provider you picked in AI settings:

- Google Gemini (`generativelanguage.googleapis.com`), using your own API key.
- An OpenAI-compatible service (default `https://api.openai.com/v1`), using your own API key.
- A local or self-hosted server whose address you enter (for example on your own network).

Nothing is sent until you start a generation. The text is processed by that provider under its own terms and privacy policy. The developer does not receive it. Do not generate from documents containing information you are not allowed to share with the provider. AI-generated content may contain inaccuracies. Review and edit cards before saving.

## Optional: crash reports and usage statistics

Crash reports and anonymous usage statistics are inherited from AnkiDroid. By default CardPlus asks before sending a crash report, and usage statistics are sent only if you opt in. You can change this in Settings. When enabled, reports are sent to the services configured in the source code (AnkiDroid's crash-report server and Google Analytics). Reports contain technical details such as device model, Android version, app version and the error; the app removes file paths and similar details from logs before sending.

## Permissions

- Internet and network state: sync, AI generation and downloading shared decks.
- Microphone: only if you record audio for a card.
- Notifications: study reminders and sync status.
- Storage access to your collection folder, and the system file picker for imports and exports.
- Boot completed, foreground service, wake lock: scheduled reminders and background sync.

## Children

CardPlus is a general-audience study tool and does not knowingly collect personal data from anyone, including children.

## Sharing and selling

The developer does not sell data and does not share data with advertisers. There are no ads and no in-app payments.

## Your choices and deletion

Delete data by clearing app storage or uninstalling. Data stored with AnkiWeb or an AI provider is controlled by that service. Ask them to delete it.

## Open-source licenses

CardPlus is released under the GPL-3.0 and AGPL-3.0 licenses, as is the software it is based on. "Anki" and "AnkiDroid" are trademarks of their respective owners.

## Contact

Open an issue at https://github.com/mahm0udtarek/AnkiPlus/issues. <!-- TODO before Play submission: add a developer contact email here; Play requires one. -->

## Changes

Changes to this policy will be posted on this page with a new date.
