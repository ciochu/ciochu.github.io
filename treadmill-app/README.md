# TreadCoach

Aplikacja na Androida (Kotlin, Jetpack Compose) do sterowania bieżnią **Corciano Giro** i innymi bieżniami
FTMS / FitShow: plany treningowe, komunikaty głosowe, wirtualny foot pod dla Garmina, tętno BLE,
Health Connect, współdzielony licznik serwisu w Firebase.

Architektura, struktura pakietów i schemat Firestore: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Stan prac

| Etap | Zakres | Status |
|---|---|---|
| 1 | Architektura, modele (domena / Room / Firestore), uprawnienia, Foreground Service, szkielet UI | ✅ |
| 2 | BLE client: skaner, FTMS + FitShow, komendy prędkości, ekran diagnostyczny | ⏳ |
| 3 | WorkoutEngine, dashboard, kreator interwałów, gotowe programy, TTS | |
| 4 | Foot pod RSC `0x1814`, tętno `0x180D`, Health Connect | |
| 5 | Firestore: bieżnia współdzielona, serwis, buty, historia, eksport TCX/FIT | |

## Budowanie

Wymagania: JDK 17+, Android SDK z platformą **android-37.2** (`sdkmanager "platforms;android-37.2"`).

```bash
./gradlew :domain:test            # testy logiki (czysta JVM)
./gradlew :app:testDebugUnitTest  # testy mapowań Room/Firestore
./gradlew :app:assembleDebug      # APK: app/build/outputs/apk/debug/app-debug.apk
```

### Firebase

1. Utwórz projekt w konsoli Firebase i dodaj aplikację Android `pl.ciochu.treadcoach`
   (dla logowania Google dodaj odcisk SHA-1 klucza debug: `./gradlew :app:signingReport`).
2. Pobierz `google-services.json` do `app/` (plik jest w `.gitignore`).
3. Włącz Authentication (Google, Email/Password) i Cloud Firestore.
4. Wdróż reguły i indeksy: `cd firebase && firebase deploy --only firestore`.

Bez `google-services.json` aplikacja się buduje. Do Etapu 4 można testować BLE bez Firebase.
