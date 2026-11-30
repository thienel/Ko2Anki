# Ko2Anki

An Android utility for turning KOReader vocabulary into Anki decks, preserving the reading context and book title alongside dictionary information.

## Features

- Read KOReader's vocabulary SQLite database without modifying it.
- Inspect vocabulary statistics and filter words by book.
- Enrich words with definitions, pronunciation, part of speech and examples.
- Use Merriam-Webster when a key is configured, with Free Dictionary fallback and a local lookup cache.
- Export `.apkg` decks with context, book metadata and available pronunciation audio.

## Requirements

- Android 8.0 / API 26 or later to run the app.
- Android Studio with Android SDK 34 and a JDK compatible with Android Gradle Plugin 8.2 to build.
- A readable copy of your KOReader vocabulary database.
- Network access for uncached dictionary lookups and audio downloads.

## Build

Open the repository in Android Studio, allow Gradle to sync, and build the `app` module. The project specifies Kotlin 1.9.22, Android Gradle Plugin 8.2.0 and Gradle 8.2.

The repository does not include the `gradlew` launcher or wrapper JAR. Android Studio needs a configured Gradle installation, or you can use a compatible local Gradle installation:

```sh
gradle :app:assembleDebug
```

The debug APK is generated under `app/build/outputs/apk/debug/`.

## Usage

Open a KOReader vocabulary database in the app, select the desired words or book, fetch dictionary information, then export and import the resulting `.apkg` into Anki or AnkiDroid. Dictionary enrichment is optional; available fields depend on provider responses.

## Source map

| File | Responsibility |
| --- | --- |
| [MainActivity.kt](app/src/main/java/com/koreader/anki/MainActivity.kt) | Android UI and workflow |
| [VocabReader.kt](app/src/main/java/com/koreader/anki/VocabReader.kt) | Read-only vocabulary database access |
| [DictionaryApi.kt](app/src/main/java/com/koreader/anki/DictionaryApi.kt) | Dictionary providers and cache |
| [AnkiExporter.kt](app/src/main/java/com/koreader/anki/AnkiExporter.kt) | Deck, note and media packaging |

Vocabulary, context and downloaded media may contain personal or third-party content. Review the selected material before sharing an exported deck.
