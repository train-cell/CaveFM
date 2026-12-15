# Cave FM · επανέλεγχος 15/12/2026

**Κατάσταση υπό επαλήθευση.** Η αναφορά C11 περιγράφει παλαιότερο working tree. Μην τη χρησιμοποιήσεις ως έγκριση έκδοσης. Αναφορά απαιτήσεων είναι το τοπικό `docs/HANDOFF.md`, το πρωτότυπο `~/CaveFM-Review-2026-12-14/CaveFM.html` και το `~/AI-Lab/vault/CaveFM_Holistic_Brainstorm.md`. Το handoff μένει τοπικό επειδή περιλαμβάνει εσωτερικές σημειώσεις και εμπίπτει στο .gitignore.

[Άνοιξε τις 16 όψεις](UI-REVIEW.html). Τα PNG δημιουργούνται από Compose σε Robolectric με ελεγχόμενο state. Η παρουσίαση δείχνει τα κύρια τμήματα κάθε οθόνης χωρίς system bars, κάτω πλοήγηση και υπόλοιπα controls. Δεν αποτελεί σύγκριση pixel προς pixel με το HTML ή δοκιμή σε S22. Για ανανέωση τρέξε StationGalleryTest και μετά `python3 scripts/render_review.py`.

## Παράδοση στον ιδιοκτήτη

**Δεν είναι πιστοποιημένο για εγκατάσταση.** Τοπικά πέρασαν 189 έλεγχοι. Δεν ολοκληρώθηκαν το πλήρες Gradle build, οι δοκιμές δικτύου, το Android Lint, το R8, η φυσική εγκατάσταση και η επαλήθευση στο S22. Δεν έγινε αλλαγή στον ζωντανό σταθμό. Το HEAD είναι `e12d8f4`. Οι αλλαγές είναι στο working tree με νέα untracked αρχεία. Το `git diff` μόνο του δεν τα περιλαμβάνει. Για να μείνουν διαθέσιμα, κράτησε ολόκληρο τον φάκελο εργασίας και το τοπικό handoff.

Τελευταία τοπική εκτέλεση στο Mac με `/private/tmp/cavefm-v2/verify`, κατόπιν `verify robo`, `verify shots` και `bash /private/tmp/cavefm-v2/extra`. Τα προσωρινά logs είναι `g25`, `f25`, `gradle23` και `adb23` στον ίδιο φάκελο. Παραμένει προειδοποίηση για το deprecated LocalClipboardManager. Το QR και η ασφάλεια της επιλογής Local only ελέγχθηκαν με fixtures. Το HTTP του Web Pad προορίζεται για έμπιστο ιδιωτικό Wi-Fi. Κράτησε τις προαιρετικές εξωτερικές λειτουργίες απενεργοποιημένες μέχρι να τις ελέγξεις.

## Τι ελέγχθηκε

Ο τοπικός έλεγχος χρησιμοποίησε JDK 17, Kotlin 2.2.21, Compose compiler, KSP/Room, JUnit 4 και Robolectric SDK 34 με υφιστάμενα dependency caches. Οι εντολές του τοπικού harness είναι στο `/private/tmp/cavefm-v2` του Mac. Δεν αντιστοιχούν σε πλήρη Gradle εργασία. Χρησιμοποίησε `scripts/verify_all.sh` σε περιβάλλον με πρόσβαση στις απαιτούμενες θύρες.

- Πέρασαν 135 JVM tests, 12 Room/thermal, 32 Compose και 2 gallery. Άλλα 8 tests εκτελέστηκαν με JUnit Request.method σε μικτές κλάσεις, 7 GeminiRouter και 1 VoiceCallInProcessor. Δεν προσμετρώνται network tests που χρειάζονται τοπικό server.
- Ανεξάρτητο δείγμα QR από node-qrcode 1.5.4. Η παλαιά μήτρα απέτυχε. Η νέα ταιριάζει σε όλα τα κελιά. Απαιτείται φυσική σάρωση και πραγματικό LAN.
- Πέρασαν η μεταγλώττιση πόρων με AAPT2, ο έλεγχος σύνταξης shell και το git diff --check. Οι αλλαγές ελέγχονται με ktlint και όριο 299 γραμμές ανά Kotlin αρχείο.
- Έγιναν χειροκίνητοι οπτικοί έλεγχοι δειγμάτων On Air, Studio, Health, Kiosk, οριζόντιας και μεγάλης γραμματοσειράς. Η παλιά δοκιμή Studio κάλυπτε μόνο ShiftStrip. Ο οριζόντιος τίτλος καλυπτόταν από το art. Η νέα διάταξη βάζει art και κείμενο σε δύο στήλες.

## Πίνακας απαιτήσεων

Στη δεξιά στήλη καταγράφεται το όριο της απόδειξης ή συγκεκριμένη εκκρεμότητα. Η ύπαρξη κώδικα και το μεμονωμένο unit test δεν αρκούν για να χαρακτηριστεί ολοκληρωμένη η διαδρομή. Οι ενδείξεις «συσκευή» και «δίκτυο» απαιτούν επιπλέον έλεγχο.

| ID | Υλοποίηση ή δοκιμή | Τι απομένει |
|---|---|---|
| UI-01 | Theme, CaveCard, CaveChip, MetricTile, DesignSystemTest | Έλεγχος κάθε οθόνης στα 2× |
| UI-02 | Health, Vault, Tuning, SystemTabsTest | Περιστροφή με ανοιχτό draft |
| UI-03 | StudioDeck, StationViewModel, BehaviorParityTest | Πραγματικό haptic |
| UI-04 | AlbumWindow, μετάβαση χρώματος 1200 ms | Αποτυχία Coil και ταχεία αλλαγή URL στη συσκευή |
| UI-05 | MeterBars, Skip, BreakDelivery | Μέτρηση με ήχο και TalkBack |
| UI-06 | KioskPage, τρία skins, dim και έξοδος | Αποκατάσταση φωτεινότητας S22 και OLED |
| UI-07 | BroadcasterEditorDialog, shiftMap, Test Voice, FX A/B | Πλήρης διαχείριση draft και ενεργού cue |
| UI-08 | PipelineUiTest, πραγματικά στάδια preview και live | Χρόνος σε εξέλιξη, διακοπή και οπτικός έλεγχος σε αργό δίκτυο |
| UI-09 | PlaylistsViewModel, list/grid, PlaylistsParityTest | Πραγματικό Spotify queue και μεταφορά context URI |
| UI-10 | TranscriptsScreen, saved history, WAV/SVG, ακριβές preview | Android chooser, φίλτρο module |
| UI-11 | AlertBanner, διορθωτικές ενέργειες | Όλες οι ταυτόχρονες βλάβες και μετάβαση στη σωστή υποκαρτέλα |
| UI-12 | OnboardingWizard, Demo, Skip, επανάληψη | Cold start και μερικό setup |
| UI-13 | SettingsRepository preview, TransferSettings, προστασία προορισμών | Έλεγχος κάθε έκδοσης import |
| UI-14 | Haptics, motion, EL/EN και παλιό layout | Υπάρχουν ακόμη αγγλικές συμβολοσειρές, χρειάζεται TalkBack |
| BE-01 | GeminiRouterTest για 404, 429, 503, DST και αποκλεισμό | Δικτυακό test κεφαλίδων |
| BE-02 | Studio, Station, System, Playlists ViewModels | Lifecycle συσκευής |
| BE-03 | DirectorReducer, DirectorLoop, BreakDelivery, ακύρωση ανά id | Stress με πραγματικό player |
| BE-04 | RouterStateStore και αποθηκευμένο FormatClock | Επανεκκίνηση διεργασίας |
| BE-05 | Room schemas 1/2, CaveFmDatabaseTest | Αναβάθμιση πάνω στα δεδομένα συσκευής |
| BE-06 | StorageGraph, AiGraph, RadioGraph | Smoke test πλήρους εφαρμογής |
| BE-07 | Registry, ScriptGenerator, VoicePipeline, local-only test | LAN συμβατό endpoint και πραγματική εναλλαγή |
| BE-08 | SwitchableMusicSource και StationTransport | Εναλλαγές χωρίς επικάλυψη ήχου |
| BE-09 | Ωριαία συντήρηση στο service, pruning και WAL | Πολύωρη λειτουργία |
| BE-10 | CaveFmService, StationCommand, boot receiver | Doze, sticky restart, γρήγορο stop/start |
| BE-11 | ci.yml, release.yml | Πράσινο CI, R8 και υπογραφή |
| BE-12 | StationGalleryTest, 16 καταστάσεις, mutation test | Δεν υπάρχει εγκεκριμένο pixel baseline για πλήρη οθόνη |
| BE-13 | ARCHITECTURE, ADRs, CHANGELOG, CONTRIBUTING | Fresh clone και επανάληψη οδηγιών |
| TEL-01 | StationHealth, SparklineCanvas | Πραγματικά κενά 7 ημερών |
| TEL-02 | AttemptTrace, Room, JSONL και pipeline ανά breakId | Πλήρης συσχέτιση με κάθε αίτημα και transaction |
| TEL-03 | ProviderObserver, EWMA και περιοδικό probe | Εκμάθηση μετά από restart |
| TEL-04 | StructuredJsonlLogger, WiringTest | Module picker και μακροχρόνιο rotation |
| TEL-05 | Readiness, StationDoctor | Επιβεβαίωση κάθε πηγής, άδειας και provider |
| TEL-06 | Private Wi-Fi bind, metrics token και Grafana | Δικτυακές δοκιμές και token revocation |
| TEL-07 | HTTPS webhook, ασφαλής αποθήκευση | MockWebServer cadence και αποτυχία δικτύου |
| TEL-08 | RequestEvent και κυλιόμενα 1h/24h | Εκτίμηση από προαιρετικό όριο, όχι πραγματικό υπόλοιπο |
| TEL-09 | ProgramMeter και underruns | Έλεγχος εξωτερικής εξόδου |
| TEL-10 | AttemptTrace, DeliveryMetrics και αιτίες | Λεπτομερέστερη διάκριση timeout ανά στάδιο |
| TEL-11 | Doctor, πραγματικό Doze και επισκευή assets | Πλήρες preflight πριν το Start |
| TEL-12 | WeeklyWrappedCard με Room 7 ημερών | Χρόνος παρατήρησης κατά προσέγγιση, όχι uptime υπηρεσίας |
| UPG-01 | DSP αλυσίδα και έλεγχοι επεξεργασίας | Δεν έχει αποδειχθεί το όριο 60 ms σε S22 ή μηδενική κατανομή μνήμης |
| UPG-02 | Callback, παρακολούθηση συνεδριών, wake και παρεμβολή θέσης | Συνδυασμός Spotify REST και MediaSession, πραγματικός χρόνος αλλαγής |
| UPG-03 | DirectorReducer.shouldFireOutro και RadioDirector | Seek, αλλαγή ουράς και πραγματική ομιλία στο outro |
| UPG-04 | Ξεχωριστή παραγωγή 2–6 εναλλαγών, τηλέφωνο μόνο στον caller | Πραγματική σύγκριση χρόνου, κόστους και ποιότητας |
| UPG-05 | StereoOutput 48 kHz με 12 ms διαφορά τη νύχτα, de-esser | Έλεγχος μονοφωνικής συμβατότητας και φυσικού ήχου |
| UPG-06 | Τρεις τύποι bed, Tuning και Pause/Resume | Ακουστική ρύθμιση |
| UPG-07 | Static, sweep, sub-drop και crossfade | Έλεγχος σε ηχείο και όλες τις εναλλαγές |
| UPG-08 | StationContinuity, μνήμη και lore | Πλήρες session arc και έλεγχος λήξης |
| UPG-09 | ListeningBehaviorTracker με privacy gate | Έλεγχος πραγματικών skips |
| UPG-10 | ContextEngine και OpenMeteoGeocoder με επιλογή πόλης | Επαλήθευση όλων των πεδίων καιρού, RSS και cache |
| UPG-11 | Noisy receiver, focus loss και επανασύνδεση | Αφαίρεση ηχείου, επιστροφή και watchdog Spotify |
| UPG-12 | Adaptive deadline, rolling p95 και shadow helper | Παράλληλη συλλογή και εμφάνιση shadow μετρήσεων |
| FEA-01 | Τοπικός LLM/TTS, token, διακόπτες και δοκιμή αποκλεισμού cloud | HTTPS endpoint σε πραγματικό LAN |
| FEA-02 | QR, status, εντολές, DJ και αφιερώσεις | Δεύτερη συσκευή, ανάκληση και rate limit ανά client |
| FEA-03 | VoiceInboxTest, WAV 5–10 s από Web Pad, συναίνεση, ξεχωριστή έγκριση Gemini και αναπαραγωγής στο κινητό | Πραγματική μεταφόρτωση, Gemini audio reply και ακρόαση δεν δοκιμάστηκαν |
| FEA-04 | ShiftHandoverCoordinator, δεύτερη φωνή, εγκεκριμένη σημείωση | Σειρά αλλαγής Spotify playlist και δύο DJ με πραγματικό TTS |
| FEA-05 | MoodMacroReducer, On Air και prompt | Πλήρης διαδρομή Undo στο UI |
| FEA-06 | 60s συνθετικό demo, τρία τοπικά WAV, StationTransport | Τα δείγματα είναι συνθετικές φωνές eSpeak, χρειάζεται φυσική ακρόαση και επιστροφή πηγής |
| FEA-07 | SAF, MediaPlayer, MediaSession και ICY | Έλεγχος με πραγματικά αρχεία και stream, χρησιμοποιείται MediaPlayer |
| FEA-08 | Quiet, music only, timer με fade τοπικού ήχου και πρωινή εκφώνηση | Χρειάζεται ενεργή υπηρεσία, δοκιμή DST και ώρας |
| FEA-09 | Saved, WAV, SVG και Android chooser | Επαλήθευση λήπτη και απώλειας αρχείου |
| FEA-10 | Τέσσερα JSON, PackInstaller, preview, επιλογή και αναίρεση | Undo μόνο στην ίδια διεργασία. Έλεγχος διακοπής μεταξύ Room και preferences |
| FEA-11 | SAF WAV/MP3, MediaCodec, ατομική αποθήκευση, soundboard | Δοκιμή σε συσκευή και διαχείριση custom clips |
| FEA-12 | Intent receiver με opt-in και token | Εξωτερική αποστολή, ανάκληση και περιορισμοί Android background |
| FEA-13 | Ωριαία συζήτηση σε διαθέσιμο bridge, όριο διάρκειας | Πραγματική ροή, συμβατότητα δύο φωνών και fallback |
| FEA-14 | RSS packs και parser | Έλεγχος πραγματικών feeds και αποτυχίας δικτύου |
| FEA-15 | Calibration με τοπικό δείγμα, tile και widget | Audio gain, widget state και quick settings στο S22 |

## Διασταύρωση με το Artifact

| Προτάσεις | Σημεία ελέγχου |
|---|---|
| A01, A02, A03, A04, A05, A06 | NextCue, KioskPage, dim, Onboarding, Transcripts και timer. Εκκρεμεί δοκιμή φωτεινότητας, πηγής και άδειας σε συσκευή. |
| A07, A08, A09, A10 | ShiftStrip, ProgramPreview, inbox, αρχική σειρά AssetFactory και rehearsal. Η πρόβα χρησιμοποιεί συνθετικές διάρκειες, η λήξη και η μεταφορά μηνύματος χρειάζονται πλήρη UI έλεγχο. |
| A11, A12 | Επαναχρησιμοποίηση dry PCM στην προεπισκόπηση. Το cue έχει αντίγραφο persona, εκκρεμεί πλήρης σύγκριση draft. |
| A13, A14, A15, A16, A17, A18 | MemoryPanel, StationContinuity, λεξικό, motifs, budget, επεισόδια και υπογραφές. Ο στόχος ομιλίας ελέγχεται πριν από το cue, μπορεί να ξεπεραστεί από το τελευταίο clip. |
| A19, A20, A21, A22 | BT, 8ωρο, Doctor και adaptive. Απαιτούνται δοκιμές πηγής, ανάκτησης και πραγματικά shadow δεδομένα. |
| A23, A24, A25, A26 | VoicePipeline, asset manifest, SAF και replay fixtures. Έλεγχος συσκευής και πραγματικών αρχείων σε εκκρεμότητα. |
| A27, A28, A29, A30 | Προεπισκόπηση κοινοποίησης, packs, οδηγός και gallery. Χρειάζεται έλεγχος από καθαρό clone και στο κινητό. |
| R01, R02, R03, R04 | Queue, mute, επιβεβαίωση και διάκριση ready/played. Κάλυψη από StationViewModel, DeliveryMetrics και UI tests. |
| R05, R06, R07, R08, R09 | AssetFactory, meter, Kiosk, wizard, αναζήτηση. Επανέλεγχος με TalkBack, φυσικό πληκτρολόγιο και rotation. |
| R10, R11, R12, R13 | Preview import, bookmark και replay, βάρδιες, language και identity. Απομένει καθολική μετάφραση του UI. |

## Συνέχεια

1. Έλεγξε `git status --short`, τα μη παρακολουθούμενα αρχεία και τις διαφορές με το αρχικό e12d8f4. Μην προσθέσεις το τοπικό handoff ή πραγματικά διαγνωστικά στο δημόσιο repository.
2. Έλεγξε το περιβάλλον με `git ls-remote origin refs/heads/main`, `adb devices -l` και `./gradlew --offline :app:testDebugUnitTest`. Σε αυτή τη συνεδρία το Git δεν έλυσε το github.com, το adb δεν άνοιξε smartsocket και το Gradle σταμάτησε στο FileLockContentionHandler με Operation not permitted. Είναι ανεξάρτητοι περιορισμοί. Το υπάρχον APK προϋπήρχε των τελευταίων edits.
3. Κλείσε τις εκκρεμότητες ανά ID με αποτυχία πριν από τη διόρθωση. Εκτέλεσε `./scripts/verify_all.sh`, `./gradlew :app:assembleRelease`, έλεγχο υπογραφής και CI. Επιβεβαίωσε πως το νέο APK περιέχει τα demo WAV, JSON και τις δηλώσεις υπηρεσιών.
4. Ο ιδιοκτήτης ανέλαβε τα επόμενα βήματα στην τελευταία οδηγία. Δεν έγινε commit, push ή εγκατάσταση από τον agent. Μη χρησιμοποιήσεις force push. Έλεγξε πρώτα το remote και για αλλαγές από άλλους agents. Επαλήθευσε το SHA μετά το push.
5. Επιβεβαίωσε τον σωστό σειριακό αριθμό του S22, το package com.cavefm, το υπάρχον πιστοποιητικό και αν παίζει η εκπομπή. Προτίμησε αναβάθμιση στη θέση της με ίδιο signing key και `adb -s SERIAL install -r APK`. Μην απεγκαταστήσεις και μην καθαρίσεις τα δεδομένα σε περίπτωση αποτυχίας. Έλεγξε πραγματικό launch, διατήρηση ρυθμίσεων και Spotify, πέντε tabs, όλους τους διακόπτες, Classic, Kiosk, startup, BT, επαναφορά και logs χωρίς προσωπικό περιεχόμενο. Μην συγχέεις τοπικό demo με live επαλήθευση.
