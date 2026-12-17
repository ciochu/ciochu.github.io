# TreadCoach

Aplikacja na Androida (Kotlin, Jetpack Compose) do sterowania bieżnią **Corciano Giro** i innymi bieżniami
FTMS / FitShow: plany treningowe, komunikaty głosowe, wirtualny foot pod dla Garmina, tętno BLE,
Health Connect, współdzielony licznik serwisu w Firebase.

Architektura, struktura pakietów i schemat Firestore: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Stan prac

| Etap | Zakres | Status |
|---|---|---|
| 1 | Architektura, modele (domena / Room / Firestore), uprawnienia, Foreground Service, szkielet UI | ✅ |
| 2 | BLE client: skaner, FTMS + FitShow, komendy prędkości, ekran diagnostyczny | ✅ (FTMS do sprawdzenia w aplikacji) |
| 3 | WorkoutEngine, dashboard, kreator interwałów, gotowe programy, TTS | ✅ |
| 4 | Foot pod RSC `0x1814`, tętno `0x180D`, Health Connect | ✅ |
| 5 | Firestore: bieżnia współdzielona, serwis, buty, historia, eksport TCX/FIT | ✅ |
| 6 | Nowy ekran główny z kartami treningów i wykresem prędkości, plan vs rzeczywistość na żywo, +/- zmieniające plan, auto-łączenie z ostatnią bieżnią | ✅ |

## Budowanie

Wymagania: JDK 17+, Android SDK z platformą **android-37.2** (`sdkmanager "platforms;android-37.2"`).

```bash
./gradlew :domain:test            # testy logiki (czysta JVM)
./gradlew :protocol:test          # kodeki FTMS / FitShow
./gradlew :app:testDebugUnitTest  # testy mapowań Room/Firestore i kreatora interwałów
./gradlew :app:assembleDebug      # APK: app/build/outputs/apk/debug/app-debug.apk
```

### Firebase

1. Utwórz projekt w konsoli Firebase i dodaj aplikację Android `pl.ciochu.treadcoach`
   (dla logowania Google dodaj odcisk SHA-1 klucza debug: `./gradlew :app:signingReport`).
2. Pobierz `google-services.json` do `app/` (plik jest w `.gitignore`).
3. Włącz Authentication (Google, Email/Password) i Cloud Firestore.
4. Wdróż reguły i indeksy: `cd firebase && firebase deploy --only firestore`.

Bez `google-services.json` aplikacja się buduje i działa lokalnie (bieżnia, treningi, historia, eksport);
konto, bieżnia współdzielona, serwis i buty pojawią się po dodaniu pliku.

Logowanie Google: w konsoli Firebase włącz dostawcę Google, dodaj SHA-1 i **pobierz plik ponownie**
(zawiera wtedy identyfikator klienta OAuth).

### Testy reguł Firestore

```bash
cd firebase && npm install && npm test   # emulator Firestore (Java 21+), 30 testów
```

## Test Etapu 2 na bieżni

1. Zainstaluj `app-debug.apk`, nadaj uprawnienia, wejdź w **Połącz z bieżnią**.
2. **Skanuj** → „LJJ-sports” (oznaczona „bieżnia?”, bo moduł nie rozgłasza FTMS) → **Połącz**.
3. Status powinien pokazać `FTMS` bez dopisku „tylko odczyt”, a „Możliwości” listę funkcji i zakres 1.0–15.0 km/h.
4. Stojąc obok pasa: **Start**, preset **3**, przyciski **+0.1/+0.5**, **Stop płynny**.
5. Wygaś ekran na minutę: w powiadomieniu powinna być aktualna prędkość, a połączenie ma przetrwać.

## Test Etapu 3 na bieżni

1. W **Ustawieniach** (ikona na ekranie głównym) wpisz tętno maksymalne, wybierz krok +/− (0.1 lub 0.5) i presety.
2. Połącz bieżnię, wejdź w **Rozpocznij trening** → np. **Trening dowolny** → **Start**.
   Bieżnia rusza po ok. 3 s; dashboard pokazuje prędkość, czas, dystans, tempo i tętno z uchwytów.
3. Sprawdź +/−, presety, **Pauza / Wznów** i **Zakończ trening** (bieżnia zwalnia po 1 km/h co sekundę, potem Stop).
4. **Kreator interwałów**: zbuduj krótki program (np. 2 × [0:30 @ 4, 0:30 @ 5]) i uruchom go.
   5 s przed każdą zmianą lektor mówi np. „Za 5 sekund przyspieszamy do 5 kilometrów na godzinę”.
5. Zgaś ekran: powiadomienie pokazuje bieżący krok, a **Zatrzymaj i rozłącz** w powiadomieniu najpierw łagodnie hamuje.

Treningi zapisują się lokalnie (Room) i czekają na wysłanie do Firestore w Etapie 5.

## Test Etapu 4

1. **Zegarek i czujniki** → włącz **Foot pod**. Po połączeniu z bieżnią status zmieni się na „Rozgłasza się”.
2. Na zegarku Garmin: Czujniki i akcesoria → Dodaj nowy → Czujnik nożny. Po sparowaniu ustaw
   „Prędkość: Zawsze”, kalibrację 100 % i uruchom aktywność **Bieżnia**. Status w aplikacji: „Wysyła dane do: …”.
   Kadencja jest szacowana z prędkości (bieżnia jej nie mierzy); prędkość i dystans są dokładne.
3. **Szukaj czujników tętna** → wybierz pas lub zegarek z włączonym nadawaniem tętna. Ostatni czujnik łączy się sam,
   gdy połączysz bieżnię. Program „Strefa tętna 2” używa go zamiast uchwytów.
4. **Health Connect** → Nadaj uprawnienia → włącz wysyłanie. Zakończony trening pojawi się jako „Bieżnia”
   z dystansem, prędkością, tętnem i kcal (jeśli bieżnia je podaje).

## Test Etapu 5 (wymaga Firebase)

1. **Konto** (ikona na ekranie głównym) → załóż konto e-mail albo zaloguj przez Google.
2. Połącz bieżnię → **Serwis bieżni** → **Zarejestruj bieżnię**. Pokażą się liczniki smarowania i pasa.
3. Domownik na swoim telefonie: zaloguj się, połącz z bieżnią → **Dołącz do bieżni** (bez kodu, bo jest obok),
   albo wpisz kod z **Zaproś**.
4. **Buty** → dodaj parę i ustaw domyślną. Przed startem programu wybierasz buty w podglądzie.
5. Po treningu: przebieg bieżni (wspólny dla wszystkich) i butów rośnie o dystans; w **Historii** są filtry,
   wykres prędkości i tętna, eksport **FIT/TCX** (np. do Garmin Connect lub Stravy) i usuwanie.
6. **Zatwierdź smarowanie** zeruje licznik przy aktualnym przebiegu i dopisuje wpis do historii serwisu.

## Test Etapu 6 (wygląd, plan na żywo, auto-łączenie)

1. Połącz się raz z bieżnią (Diagnostyka BLE). Zamknij aplikację i otwórz ją ponownie: karta u góry ekranu głównego powinna sama przejść w „Łączenie…”, a potem w „Połączono”.
2. Naciśnij **Rozłącz**: aplikacja nie łączy się ponownie sama, dopóki nie naciśniesz **Połącz**. Wyłączenie i włączenie Bluetooth też uruchamia auto-łączenie, chyba że wcześniej było ręczne rozłączenie.
3. Na ekranie głównym karty treningów pokazują profil prędkości jak na konsoli bieżni (kolumna = odcinek, szerokość = czas, kolor = prędkość). Stuknij kartę → podgląd → **Start**.
4. W trakcie treningu: wykres planu z kursorem i białą linią rzeczywistej prędkości, obok siebie **AKTUALNA** i **PLAN**.
   - Tryb **Cały plan**: +/- przesuwa bieżący i wszystkie kolejne odcinki (np. +0,5 km/h). Zapowiedzi głosowe używają już nowych prędkości.
   - Tryb **Ten odcinek**: zmiana tylko do końca bieżącego odcinka.
   - **Wróć do planu** cofa przesunięcie.
