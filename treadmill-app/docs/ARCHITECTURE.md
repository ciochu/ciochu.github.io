# TreadCoach: architektura

Aplikacja na Androida do sterowania bieżnią **Corciano Giro** (i innymi zgodnymi z FTMS / FitShow),
z planami treningowymi, wirtualnym foot podem dla Garmina, odbiorem tętna BLE, Health Connect
oraz współdzielonym licznikiem serwisu w Firebase.

## 1. Moduły Gradle

| Moduł | Typ | Zawartość | Dlaczego osobno |
|---|---|---|---|
| `:domain` | Kotlin/JVM (bez Androida) | modele, kontrakty repozytoriów, logika czysta (liczniki serwisu, programy, tempo) | szybkie testy JVM bez emulatora; wymusza brak zależności od `android.*` |
| `:protocol` *(Etap 2)* | Kotlin/JVM | kodeki ramek: FTMS `0x2ACD`/`0x2AD9`, FitShow `0xFFF0` (XOR), RSC `0x2A53`, HR `0x2A37` | parsowanie bajtów to najbardziej podatna na błędy część, więc w 100% testowana jednostkowo |
| `:app` | Android | UI (Compose), DI (Hilt), BLE (GATT client/server), Foreground Service, Room, Firestore, TTS, Health Connect | wszystko, co wymaga SDK Androida |

`WorkoutEngine` (Etap 3) też trafi do `:domain`. To czysta maszyna stanów sterowana zegarem
(`kotlinx.coroutines.test` pozwala przewijać czas), z interfejsami `TreadmillController` i `VoiceAnnouncer`
implementowanymi w `:app`.

## 2. Struktura pakietów

```
pl.ciochu.treadcoach
├── domain/                         (:domain)
│   ├── model/                      Treadmill, ServiceCounter, MaintenanceEvent, UserProfile, HrZones,
│   │   │                           Shoe, Workout, TelemetrySample, WorkoutStats
│   │   ├── program/                WorkoutProgram, ProgramBlock (ProgramStep | RepeatBlock),
│   │   │                           StepGoal (Duration | Distance | Open), StepTarget (Speed | HrZone | Free)
│   │   └── live/                   TreadmillLiveData, TreadmillConnection, DiscoveredDevice
│   ├── repository/                 Auth/User/Treadmill/Shoe/Workout/ProgramRepository (interfejsy)
│   ├── util/                       Pace (km/h ↔ min/km, formatowanie)
│   ├── engine/                     WorkoutEngine (tik 1 Hz: kroki, zapowiedź T−5 s, regulacja HR,
│   │                               pilnowanie celu, pauza, łagodny stop), WorkoutState
│   ├── programs/                   BuiltInPrograms (Walking Pad, Fat Burn ×2, HIIT, Piramida, Strefa HR 2)
│   ├── voice/                      VoiceAnnouncer (interfejs), VoiceMessages (polska odmiana liczebników)
│   └── export/                     TcxWriter, FitWriter (plik aktywności: bieg, bieżnia)
│
├── protocol/                       (:protocol)
│   ├── BleUuids, TreadmillDetector wykrywanie protokołu (reklama → podpowiedź, GATT → decyzja)
│   ├── ftms/                       FtmsTreadmillData, FtmsCommand/FtmsResponse, zakresy, Feature, Status
│   ├── fitshow/                    FitShowCodec (XOR), FitShowFrameAssembler, FitShowStatus (niezweryfikowane)
│   ├── rsc/                        RscMeasurement (1/256 m/s, kadencja szacowana z prędkości)
│   └── hr/                         HeartRateMeasurement (uint8/uint16, kontakt, energia, RR)
│
└── (:app)
    ├── TreadCoachApp, MainActivity
    ├── core/
    │   ├── di/                     AppModule (dispatchery, ApplicationScope), DatabaseModule, FirebaseModule,
    │   │                           BleModule
    │   ├── permissions/            AppPermissions (zestawy uprawnień zależne od API)
    │   └── notifications/          NotificationChannels
    ├── ble/
    │   ├── BleLog                  bufor ruchu BLE (TX/RX/INFO) dla ekranu diagnostycznego
    │   ├── scanner/                BleScanner: skan bez filtrów sprzętowych + klasyfikacja w kodzie
    │   ├── gatt/                   GattConnection: kolejka operacji GATT (1 naraz, timeout), subskrypcje
    │   ├── treadmill/              TreadmillManager (TreadmillController, singleton), TreadmillClient →
    │   │                           FtmsTreadmillClient, FitShowTreadmillClient
    │   ├── hr/                     HeartRateMonitor (0x180D/0x2A37, auto-reconnect)
    │   └── footpod/                RscFootPodServer (BluetoothGattServer + BluetoothLeAdvertiser)
    ├── sensors/                    SensorHub: foot pod gdy bieżnia połączona, auto-łączenie pasa HR
    ├── service/
    │   └── WorkoutSessionService   Foreground Service (connectedDevice): trzyma proces przy życiu,
    │                               powiadomienie z krokiem treningu, „Zatrzymaj” = łagodny stop
    ├── workout/                    WorkoutSessionController: jeden WorkoutEngine w ApplicationScope,
    │                               zapis do Room (IN_PROGRESS → PENDING), odzysk po przerwaniu
    ├── settings/                   UserPreferences (DataStore): głos, krok +/−, presety, HRmax, buty
    ├── tts/                        AndroidVoiceAnnouncer (TextToSpeech, pl-PL, audio focus „duck”)
    ├── health/                     HealthConnectExporter (ExerciseSession + HR + Distance + Speed + kcal)
    ├── data/
    │   ├── local/                  Room: TreadCoachDatabase, entity/, dao/, mapper/
    │   ├── remote/firestore/       FirestorePaths, dto/, FirestoreMappers
    │   ├── remote/auth/            AuthManager (e-mail/hasło, Google przez Credential Manager), FirebaseGate
    │   ├── repository/             LocalProgramRepository, FirestoreTreadmillRepository, FirestoreShoeRepository
    │   └── sync/                   SyncManager: outbox treningów (1 batch: trening + buty + licznik bieżni),
    │                               programy, profil ↔ ustawienia, pobieranie historii z innych telefonów
    └── ui/
        ├── theme/                  ciemny motyw, duże cyfry monospace na dashboard
        ├── permissions/            PermissionGate (BLE + powiadomienia + włączenie BT)
        ├── navigation/             AppNavHost, Route (type-safe, kotlinx.serialization)
        ├── home/                   ekran główny (+ alerty serwisowe w E5)
        ├── diagnostics/            skaner BLE, drzewo usług/charakterystyk, test zmiany prędkości
        ├── workout/                Dashboard (kafelki, +/-, presety, pauza/dalej/stop, podsumowanie)
        ├── programs/               lista programów + podgląd, kreator interwałów (ProgramDraft)
        ├── settings/               ustawienia treningu
        ├── sensors/                foot pod, pas HR, Health Connect
        ├── account/                logowanie, synchronizacja
        ├── maintenance/            rejestracja/dołączanie, smarowanie, wymiana pasa, historia serwisu, kody
        ├── shoes/                  lista, zużycie, domyślna para (wybór butów przy starcie programu)
        └── history/                lista + filtry, szczegóły z wykresem, eksport TCX/FIT, Health Connect
```

### Przepływ danych podczas treningu

```
 Bieżnia ──BLE notify──▶ TreadmillClient ──Flow<TreadmillLiveData>──┐
 Zegarek/pas ──0x2A37──▶ HeartRateClient ──Flow<Int>───────────────┤
                                                                    ▼
                     WorkoutSessionController (ApplicationScope; proces trzyma WorkoutSessionService)
                                    └─ WorkoutEngine (stan: krok, czas, dystans)
                                         ├─ setSpeed() ─▶ TreadmillClient (FTMS 0x02 / FitShow)
                                         ├─ T-5 s ─────▶ VoiceAnnouncer (TTS)
                                         ├─ 1 Hz ──────▶ RscFootPodServer ─▶ Garmin
                                         ├─ 1 Hz ──────▶ Room (telemetry_samples)
                                         └─ StateFlow<WorkoutState> ─▶ Dashboard (Compose)
 Po zakończeniu: Room → downsample 5 s → Firestore batch (workout + buty + licznik bieżni)
                                       → Health Connect
```

Połączenie BLE (`TreadmillManager`) i trening (`WorkoutSessionController`) to singletony w
`ApplicationScope`; `WorkoutSessionService` (foreground, connectedDevice) utrzymuje proces, dopóki
bieżnia jest połączona. UI tylko obserwuje `StateFlow<WorkoutState>` i wysyła komendy
(`changeSpeedBy`, `setSpeed`, `pause`, `skipStep`, `stop`). Dzięki temu wygaszenie ekranu albo
zniszczenie Activity nie przerywa treningu. Ręczna zmiana prędkości wyłącza pilnowanie celu do
końca kroku; nowy krok przywraca jego prędkość.

## 3. Schemat Firestore

```
treadmills/{treadmillId}
  name: string                    "Corciano Giro"
  bleDeviceId: string             "AA:BB:CC:DD:EE:FF" (adres BLE, wielkie litery)
  protocol: "FTMS" | "FITSHOW"
  ownerUid: string
  authorizedUserUids: string[]    zawsze zawiera ownerUid → jedno zapytanie array-contains
  totalDistanceKm: number         WSPÓLNY przebieg (FieldValue.increment)
  lastLubricationKm: number       lubricationIntervalKm: number (np. 150 / 300)
  lastLubricationAt: timestamp    lastLubricationByUid: string
  lastBeltChangeKm: number        beltChangeIntervalKm: number (np. 2500)
  lastBeltChangeAt: timestamp     lastBeltChangeByUid: string
  minSpeedKmh, maxSpeedKmh: number
  joinProof: string               ostatni dowód dołączenia (kod lub BLE id), sprawdzany przez reguły
  createdAt, updatedAt: timestamp

treadmills/{treadmillId}/maintenanceLog/{eventId}       (tylko dopisywanie)
  type: "LUBRICATION" | "BELT_CHANGE"
  atKm: number
  performedByUid, performedByName: string
  performedAt: timestamp
  note: string?

deviceIndex/{BLE_ADRES_BEZ_DWUKROPKÓW}                  → { treadmillId }
inviteCodes/{KOD}                                       → { treadmillId, treadmillName, createdBy, expiresAt }

users/{uid}
  displayName, email
  weightKg, birthYear, maxHr, restingHr
  hrZoneBounds: number[10]        5 par [od, do] (Firestore nie obsługuje tablic w tablicach)
  unitSystem: "METRIC" | "IMPERIAL"
  speedStepKmh: 0.1 | 0.5
  speedPresetsKmh: number[]       [3, 5, 6, 8, 10]
  voiceCuesEnabled: bool
  defaultTreadmillId: string?

users/{uid}/shoes/{shoeId}
  name, brand
  initialKm, currentKm, maxKm     currentKm zawiera initialKm
  isActive, isDefault: bool

users/{uid}/workouts/{workoutId}  (id = UUID wygenerowany na telefonie, więc ponowienie zapisu jest idempotentne)
  treadmillId, programId, programName
  startedAt: timestamp            („timestamp” ze specyfikacji)
  durationSec, distanceKm, avgSpeedKmh, maxSpeedKmh, avgHr, maxHr, caloriesKcal
  shoeId
  telemetry: [{ t, v, d, hr?, inc?, cad? }]   próbka co ~5 s, krótkie klucze
  syncedAt: timestamp

users/{uid}/customPrograms/{programId}
  name, category, description
  blocks: [ {type:"step", name, kind, goal:{type,seconds|meters}, target:{type,...}, cue?}
          | {type:"repeat", times, steps:[...]} ]
  updatedAt
```

### Zapis zakończonego treningu (jeden atomowy `WriteBatch`)

1. `users/{uid}/workouts/{id}`: `set(dto)`
2. `users/{uid}/shoes/{shoeId}`: `update(currentKm = increment(distanceKm))`
3. `treadmills/{tid}`: `update(totalDistanceKm = increment(distanceKm))`

`increment` działa poprawnie przy równoczesnych treningach kilku osób, a batch trafia do kolejki
offline Firestore, jeśli nie ma sieci. Przed wysłaniem trening jest zapisany w Room (`PENDING`),
więc nie zginie nawet po wyczyszczeniu cache Firestore.

### Dlaczego telemetria w dokumencie, a nie w podkolekcji

Trening 2 h z próbką co 5 s to ok. 1 440 punktów × ~40 B ≈ 60 KB, czyli daleko od limitu 1 MiB.
Jeden odczyt dokumentu daje cały wykres. Pole `telemetry` jest wyłączone z indeksowania
(`fieldOverrides`). Pełna rozdzielczość (1 Hz) zostaje lokalnie w Room.

### Dołączanie do bieżni (wielu użytkowników)

- **Kod zaproszenia:** członek tworzy `inviteCodes/{KOD}` (ważny ≤ 7 dni). Nowy użytkownik czyta kod
  (`get`, bez `list`), dopisuje siebie do `authorizedUserUids` i ustawia `joinProof = KOD`.
  Reguła sprawdza, że kod istnieje, wskazuje tę bieżnię i nie wygasł.
- **Skan BLE:** aplikacja widzi adres bieżni, czyta `deviceIndex/{adres}` → `treadmillId` i dołącza z
  `joinProof = bleDeviceId`. Dowodem jest fizyczna obecność przy bieżni.

Szkic reguł jest w [`firebase/firestore.rules`](../firebase/firestore.rules). W Etapie 5 zostaną
przetestowane na emulatorze.

## 4. Room (lokalnie)

| Tabela | Rola |
|---|---|
| `workouts` | outbox + historia; `syncStatus`: `IN_PROGRESS` (odzyskiwanie po crashu) → `PENDING` → `SYNCED` / `FAILED` |
| `telemetry_samples` | próbki 1 Hz, FK z kaskadowym usuwaniem |
| `custom_programs` | cache własnych planów (bloki jako JSON, kotlinx.serialization) |
| `known_devices` | sparowane bieżnie i czujniki HR do automatycznego łączenia |

Schemat eksportowany do `app/schemas/` (migracje od wersji 1).

## 5. Uprawnienia Androida

| Uprawnienie | API | Po co |
|---|---|---|
| `BLUETOOTH`, `BLUETOOTH_ADMIN` | ≤ 30 | BLE na Androidzie 8–11 |
| `ACCESS_FINE_LOCATION` | ≤ 30 | bez niego skan BLE nic nie zwraca na API ≤ 30 |
| `BLUETOOTH_SCAN` (`neverForLocation`) | ≥ 31 | skaner |
| `BLUETOOTH_CONNECT` | ≥ 31 | GATT client (bieżnia, HR) i GATT server (foot pod) |
| `BLUETOOTH_ADVERTISE` | ≥ 31 | rozgłaszanie RSC `0x1814` dla Garmina |
| `FOREGROUND_SERVICE` + `_CONNECTED_DEVICE` | ≥ 28 / ≥ 34 | trening przy wygaszonym ekranie |
| `POST_NOTIFICATIONS` | ≥ 33 | widoczne powiadomienie sesji i alerty serwisowe |
| `WAKE_LOCK` | – | timer w trakcie Doze |
| `health.*` (Exercise, HR, Distance, Speed, kcal) | Health Connect | zgoda w UI Health Connect, nie w dialogu runtime |

`PermissionGate` prosi o BLE i powiadomienia przy pierwszym uruchomieniu, sprawdza stan przy każdym
`ON_RESUME`, rozpoznaje trwałą odmowę („Otwórz ustawienia”) i prosi o włączenie Bluetooth.
`WorkoutSessionService` sprawdza uprawnienia przed `startForeground`, bo Android 14+ rzuca
`SecurityException` dla FGS typu `connectedDevice` bez nich.

## 6. Zbadany sprzęt: Corciano Giro (nRF Connect)

| Element | Wartość |
|---|---|
| Nazwa w reklamie | `LJJ-sports` (Manufacturer `LJJ-sports`, Model `_SPORTS_HJL1.10`, Serial `1909-BLE`, HW 1.0.0, FW 6.1.2) |
| Usługi w reklamie | `0x180A`, `0xFEE7` (Tencent/WeChat), `0xFFB0` (producent), **bez `0x1826`** |
| Usługi w GATT | `0x180A`, `0xFEE7` (`FEC7` W, `FEC8` I, `FEC9` R = MAC), `0xFFB0`, **`0x1826` Fitness Machine** |
| `0x2ACC` Feature | Total Distance, Inclination, Expended Energy, Heart Rate, Elapsed Time; Target: Speed, Inclination |
| `0x2AD4` Speed Range | 1.0–15.0 km/h, krok 0.1 |
| `0x2AD5` Inclination Range | 0–10 % |
| `0x2AD7` HR Range | `00 C7 01` (niepoprawna długość, ignorujemy) |
| W usłudze FTMS dodatkowo | `d18d2c10-c44c-11e8-a355-529269fb1459` (WRITE, nieznana) |

Wnioski dla Etapu 2:
- **Skaner nie może filtrować wyłącznie po `0x1826`**, bo moduł go nie rozgłasza. Filtr: UUID `0x1826`/`0xFFF0`/`0xFFB0`
  lub nazwa `LJJ-*`/`FS-*`, a ostateczny protokół ustalany jest po `discoverServices()`.
- Sterowanie przez FTMS (`0x2AD9`) **potwierdzone** w nRF Connect: `00` → `07` → `02 F4 01` → `08 01`.
- Limity prędkości i nachylenia czytane z `0x2AD4`/`0x2AD5` po połączeniu.

## 7. Decyzje i ryzyka

- **FTMS vs FitShow:** wykrywanie po UUID z rekordu reklamowego, a po połączeniu weryfikacja usług.
  Jeśli FTMS jest obecny, ale Control Point odpowiada `0x80 0x00 0x03` (*Op Code Not Supported* / brak
  kontroli), a moduł ma też `0xFFF0`, sterowanie przechodzi na FitShow, a dane mogą dalej płynąć z FTMS.
- **Bezpieczeństwo:** każda zmiana prędkości z programu jest ograniczona do `Treadmill.speedLimits`
  (z FTMS `0x2AD4`, jeśli bieżnia podaje). Stop/koniec wykonuje rampę w dół (np. −1 km/h co 1 s) zamiast
  natychmiastowego `0x08`. Utrata BLE w trakcie treningu: ostrzeżenie dźwiękowe i próba ponownego
  połączenia; nigdy nie przyspieszamy „na ślepo” po odzyskaniu łącza.
- **Wersje:** Kotlin 2.4.21, bo Hilt 2.61 nie czyta jeszcze metadanych Kotlina 2.5. `compileSdk` 37.2
  wymagają najnowsze AndroidX/Compose; `targetSdk` 35 zgodnie ze specyfikacją.
- **Chmura opcjonalna:** bez `google-services.json` nie ma `FirebaseApp`; `FirebaseGate` to wykrywa, a
  treningi, programy, historia i eksport działają lokalnie. Bieżnia współdzielona, serwis i buty wymagają konta.
- **Room jako źródło prawdy:** wiersze mają właściciela `local`, kopia w chmurze leży pod `users/{uid}`.
  Synchronizacja rusza po zalogowaniu, po każdym treningu i ręcznie z ekranu konta.
- **Brak podwójnego liczenia km:** batch treningu trafia do trwałej kolejki zapisu Firestore i wiersz od razu
  dostaje `SYNCED`; SDK dostarczy go po powrocie sieci (także po restarcie). Odrzucenie przez reguły → `FAILED`
  (ponowienie z ekranu konta). Licznik bieżni rośnie tylko, gdy telefon zna powiązanie adres BLE → id bieżni.
- **Serwis wymaga internetu:** zatwierdzenie smarowania czyta aktualny przebieg w transakcji, bo reguły
  wymagają dokładnie tej wartości; transakcje nie działają offline.
- **Usuwanie treningu** nie cofa km butów ani licznika bieżni (reguły pozwalają licznikowi tylko rosnąć).


## Etap 6: profil prędkości, plan na żywo, auto-łączenie

- `domain/model/program/SpeedProfile.kt`: `ProfileBar` to jedna kolumna wykresu (czas, km/h, tryb SPEED / HR / FREE). `TracePoint` to rzeczywista prędkość na osi czasu planu. `SpeedProfile.of(program)` liczy profil dla kart programów.
- `WorkoutEngine`:
  - Bazowe prędkości kroków plus `stepOffset` na krok.
  - `adjustPlanBy(delta)` przesuwa bieżący i kolejne kroki prędkościowe. Kroki HR i wolne zmienia tylko na bieżąco.
  - `resetPlan()` cofa przesunięcie.
  - Szerokości zakończonych kroków są zamrażane, więc wykres za kursorem się nie przesuwa.
  - Ślad prędkości ma najwyżej ok. 400 punktów.
  - `WorkoutState` niesie: `profile`, `planPositionSec`, `trace`, `plannedSpeedKmh`, `planOffsetKmh`.
- `ui/common/SpeedProfileChart.kt`: wykres w stylu konsoli bieżni (komórki „LED” po 1 km/h, kolor od chłodnego do czerwonego), z kursorem i białą linią rzeczywistej prędkości.
- `ble/treadmill/TreadmillAutoConnect.kt` łączy z ostatnią bieżnią (`KnownDeviceDao.lastAutoConnect`):
  - przy starcie aplikacji i powrocie na ekran główny,
  - po włączeniu Bluetooth,
  - 3 próby po utracie połączenia (co 5 s, 10 s, 15 s).
  - `TreadmillManager.disconnectByUser()` wyłącza auto-łączenie do następnego ręcznego połączenia.
