> **Ιστορική αναφορά C11.** Ο επανέλεγχος βρήκε ελλείψεις στην ενσωμάτωση. Για τρέχουσα κάλυψη, αποτελέσματα και εμπόδια άνοιξε το [VERIFICATION.md](VERIFICATION.md).

# CaveFM · Τελική Αναφορά Υλοποίησης (Slice 7 κλείσιμο)

**14 Δεκ 2026 · ~/CaveFM · αρχικό HEAD e12d8f4 · όλη η εργασία στο working tree (τοπικό, χωρίς remote).**

Αυτή η αναφορά κλείνει το υπόλοιπο scope του `docs/HANDOFF.md` μετά το C09:
`BE-11`, `BE-13`, `A29`, CI v5, R8 release, deploy hardening, τεκμηρίωση και τελική επαλήθευση.

## Τι ήταν ανοιχτό πριν από αυτή τη συνεδρία

Τα checkpoints C01–C09 ήταν ήδη υλοποιημένα στο working tree (188/188 JVM+Robolectric στο C09).
Το υπόλοιπο scope ήταν το **Slice 7**: BE-11 (CI v5 + signed R8 release), BE-13 (ARCHITECTURE/ADRs/CHANGELOG),
A29 (οδηγός πρώτης συνεισφοράς), deploy hardening, και η τελική αναφορά με ό,τι δοκιμάστηκε και ό,τι
χρειάζεται συσκευή.

## Τι διαπιστώθηκε και διορθώθηκε σε αυτή τη συνεδρία

1. **`CaveFmNavHost.kt` ήταν 324 LOC** (όριο <300). Διασπάστηκε: η onboarding πύλη και η σύνδεση της
   καρτέλας System εξήχθησαν στο νέο `ui/navigation/NavHostPanels.kt` (`OnboardingGate`, `SystemTabPanel`,
   `replayWav`). Το NavHost έπεσε στα **276 LOC**, τα panels στα **132 LOC**. Συμπεριφορά αμετάβλητη
   (ίδια callbacks, ίδια ροή On Air → Playlists → Studio → Logs → System).
2. **CONTRIBUTING Recipe A έδειχνε σε ανύπαρκτο αρχείο** (`SegmentType.kt`). Το enum `SegmentType`
   ζει στο `domain/model/Persona.kt` — διορθώθηκε το path. Τα Recipes B/C επαληθεύτηκαν ότι δείχνουν
   υπάρχοντα αρχεία και tests.
3. **Τοπικό harness (`/private/tmp/cavefm-v2/build`) ήταν σπασμένο** μετά την προσθήκη widget resources
   (C08) και compose-ui-test suites (C09):
   - Αναδημιουργήθηκε το παραγόμενο `R` (aapt2 compile+link από το τρέχον `app/src/main/res`, με
     `cavefm_widget`/`widget_*` IDs) και το `res.jar`.
   - Αναδημιουργήθηκε το `res.apk` (τραπεζάκι πόρων Robolectric) ώστε τα IDs να ταιριάζουν με το νέο R.
   - Προστέθηκαν στην classpath τα jars compose-ui-test, ui-test-junit4, androidx.test ext-junit/core/
     runner/annotation, espresso-core και hamcrest/hamcrest-library (από τα υπάρχοντα Gradle caches).
   - Διορθώθηκε η ανακάλυψη tests (cwd `app/` για το `../station-packs` όπως στο Gradle, λίστα κλάσεων
     από `src/test/java`).
   - Προστέθηκε merged manifest με `ComponentActivity` για τα Robolectric compose parity tests.
4. **Αποτυχία `stationPacksRoundTripAllFourPacks…`** ήταν μόνο harness cwd (έβλεπε 1 pack αντί 4).
   Με το σωστό cwd και τα 4 JSON στο `station-packs/` περνά.

## Τελικά αποτελέσματα επαλήθευσης (τοπικά, χωρίς sockets)

- **JVM suite:** 124/124 OK (`/private/tmp/cavefm-v2/build`).
- **Robolectric:** 20/20 OK — CaveFmDatabaseTest + TelemetryAndThermalProbeTest (12) και
  LegacyCallbackParityTest + SystemAndVaultParityTest (8), σε ξεχωριστά JVM ανά ομάδα.
- **Visual gallery (StationGalleryTest):** 2/2 OK, 6 ομάδες golden, pixel-diff mutation ελέγχος.
- **Hygiene scans:** 0 hardcoded secrets, 0 endpoint παραβίασης, 0 ετικέτας ad, 0 όρων ToS, 0 εκτός
  scope δαίμονα, 0 εμπορικού σήματος στο applicationId.
- **LOC cap:** κανένα `.kt` ≥ 300 γραμμές (μεγιστο CaveFmNavHost 276).
- **ktlint:** τα τροποποιημένα αρχεία περνούν το τοπικό `format`/`Check`.

## Ό,τι χρειάζεται πραγματική συσκευή (S22) — δεν επαληθεύτηκε εδώ

- BT A2DP ροή, απώλεια εξόδου και watchdog επανασύνδεσης (UPG-11).
- Θερμοκρασία/μπαταρία/8ωρη παραμονή και soak monitor (TEL, A20).
- TalkBack από 3 m, IME, περιστροφή σε Kiosk (UI-06, A02–A03).
- Πραγματικά API (Gemini 429/404, Spotify PKCE, oMLX LAN) και MSAA απόκριση.
- Επανεκκίνηση συσκευής και περιορισμός BOOT_COMPLETED mediaPlayback (Android 15+).

## Red Team έλεγχος (αυτή τη συνεδρία)

- Νέα tests που λείπαν και προστέθηκαν: `DesignSystemTest` (UI-01: 360dp + font 2×, ίσο πλάτος 11:11/00:00
  με tabular digits, μία υλοποίηση chip/card/pad/metric/sparkline, contrast κυανού), `SystemTabsTest`
  (UI-02: draft Tuning επιβιώνει αλλαγή tab, το Health δεν εμφανίζει ωμό κλειδί, τα αλλαγές tab δεν καλούν
  refreshKeys), και δύο R03 tests στο `StationViewModelTest` (διπλό tap γράφει μία φορά + undo ακυρώνει το
  σωστό id· αποτυχία insert κρατά τη φόρμα και δεν ανακοινώνει επιτυχία).
- Υλοποιήθηκε το R03 undo: το `ShoutoutSource` seam επέστρεψε id και απέκτησε `undo(id)`· το
  `StationViewModel` κρατά `lastShoutoutId` και εκθέτει `undoLastShoutout()`· το `StudioDeck` εμφανίζει
  κουμπί Αναίρεσης.
- Mutation audit: αφαίρεση του clear του `lastShoutoutId` στο `undoLastShoutout` έκανε RED ακριβώς το
  `shoutoutDoubleTapWritesOnceAndUndoCancelsCorrectId` (1/126)· με την επαναφορά ξαναέγινε GREEN.
- Τελικό αποτέλεσμα: JVM 126/126, Robolectric 24/24 (12 DB/thermal + 12 parity/design/system), gallery 2/2,
  ktlint καθαρό, LOC cap OK.

## Οδηγίες λειτουργίας / απενεργοποίησης opt-in λειτουργιών

Όλες οι τοπικές γέφυρες είναι OFF by default και κλείνουν από το System → Health/Vault/Tuning:
LAN Prometheus `:10880`, Couch Remote `:10881`, outbound webhook, τοπικό LAN AI, NotificationListener,
Intent automation, Demo mode. καμία από αυτές δεν ανοίγει port χωρίς ρητή επιλογή και ξεχωριστό
ανακλήσιμο token.

## Επόμενο βήμα

Commit του Slice 7 (με άδεια του ιδιοκτήτη), μετά προαιρετικά το release tag `v2.0.0` για να τρέξει
το `release.yml` (απαιτεί τα signing secrets στο GitHub).
---

## Προσθήκη C11 · Callback parity (επανεξέταση από την αρχή μετά το C10)

Ο κύκλος επαναλήφθηκε πλήρως από την αρχή (`format` → `ksp` → `build` → `build robo` → `build shots`).
Ο υποχρεωτικός κατάλογος callbacks του HANDOFF δεν καλυπτόταν από Compose semantics tests για τα
παρακάτω ζευγάρια οθόνη–callback, και κλείστηκαν όλα τώρα:

- **OnAirScreen** — start/stop, mute/unmute, kiosk toggle, Open Spotify, route-loss «Resume».
- **StudioDeck** — Force Break / Stinger / Skit pads, Shoutout sheet (insert + undo με σωστό id), BroadcasterStrip override.
- **KioskDisplay** — Exit kiosk, διπλό tap εξόδου, απόφαση εξόδου όταν χάθηκε το ηχείο.
- **BroadcasterEditorDialog** — Save (με τον φύλακα κενών «Save anyway»), Cancel/Dismiss, Delete με επιβεβαίωση.
- **PlaylistsScreen** — Connect Spotify, Play playlist, Assign to shift, Liked playback, Queue & dedicate (με requestedTrackUri).
- **PlaylistItemCards** — Play (playlist + track) μαζί με Assign/Dedicate.
- **StudioScreen** — Cancel build, Edit→Save, Delete με επιβεβαίωση, Browse Assets→Play/Regen.
- **TranscriptsScreen** — Replay Audio για υπάρχον WAV.
- **TelemetrySettingsScreen** — Disconnect Spotify, Import (preview→Apply + Invalid JSON), Tuning update.

Αλλαγή παραγωγικού κώδικα: προστέθηκε το seam `SpotifyLibrary` (το `SpotifyApiClient` το υλοποιεί) και
το `PlaylistsViewModel` δέχεται τώρα `api + shoutouts + clock` με δεύτερο constructor από το `AppContainer` —
η παραγωγική ροή και το round trip των ρυθμίσεων έμειναν αμετάβλητα.

Νέα tests: `ConsoleParityGapsTest` (7), `PlaylistsParityTest` (2), `StudioLogsSystemParityTest` (4),
`BehaviorParityTest` (7: meter «Music playing» χωρίς ψευδό ποσοστό, Browser connect, About dialog,
voice/FX chips, dedication badge, segment filters, PRE-GEN % marker).

Τελικά αποτελέσματα: JVM 126/126, Robolectric 12/12 (DB/thermal) + 32/32 (UI parity), gallery 2/2,
ktlint καθαρό, LOC cap OK (μέγιστο νέο αρχείο 260 γραμμές), hygiene scans 0.
Ανοιχτά παραμένουν μόνο όσα απαιτούν πραγματική συσκευή (BT, θερμοκρασία, soak, TalkBack, ζωντανά API)
και το προαιρετικό release tag `v2.0.0`.
