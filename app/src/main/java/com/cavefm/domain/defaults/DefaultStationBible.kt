package com.cavefm.domain.defaults

import com.cavefm.domain.model.DjPersona
import com.cavefm.domain.model.FxPreset
import com.cavefm.domain.model.PrebuiltScript
import com.cavefm.domain.model.SegmentType

/**
 * Cave FM 108.8 station bible: the three default DJs, the pre-built studio
 * scripts (stingers, parody skits, offline fallbacks) rendered once by the
 * in-app Asset Factory. Everything here is editable in the app UI.
 */
object DefaultStationBible {
    val defaultPersonas: List<DjPersona> =
        listOf(
            DjPersona(
                name = "Static",
                subtitle = "Ο Κυνικός",
                startHour = 7,
                endHour = 15,
                voiceName = "Charon",
                fallbackVoiceName = "Fenrir",
                fxPreset = FxPreset.FM_BROADCAST,
                directorsNote = "Dry Athenian underground FM host, third black espresso, zero patience for morning traffic.",
                styleRules =
                    "Natural everyday Athenian Greek with sharp English slang/titles. " +
                        "Deadpan sarcastic pauses, roasts traffic and toxic positivity. Never cheerful.",
                isDefault = true,
            ),
            DjPersona(
                name = "Vex",
                subtitle = "The Hype Man",
                startHour = 15,
                endHour = 23,
                voiceName = "Puck",
                fallbackVoiceName = "Orus",
                fxPreset = FxPreset.PIRATE_GRITTY,
                directorsNote = "High-voltage Athenian club and fight-night announcer, leaning close to the mic.",
                styleRules =
                    "Punchy modern Greek mixed naturally with club/music English. " +
                        "Infectious adrenaline, sharp arena-walkout intros, live shoutouts and roasts.",
                isDefault = true,
            ),
            DjPersona(
                name = "Echo",
                subtitle = "The Night Watcher",
                startHour = 23,
                endHour = 7,
                voiceName = "Enceladus",
                fallbackVoiceName = "Aoede",
                fxPreset = FxPreset.LATE_NIGHT_INTIMATE,
                directorsNote = "Hypnotic 3 AM Athens pirate-radio voice, very close mic, unhurried cinematic cadence.",
                styleRules =
                    "Intimate natural spoken Greek blended softly with English song titles & midnight phrases. " +
                        "3 AM philosophy, urban legends, eerie signal-interference lore.",
                isDefault = true,
            ),
        )

    /** 15 station stingers (2-5s), spread across the three host voices. */
    val stingers: List<PrebuiltScript> =
        listOf(
            stinger("Cave FM. Εκπέμπουμε από υπόγειο χωρίς παράθυρα, χωρίς φως και χωρίς άδεια.", "Static"),
            stinger("Μην πειράζεις τη συχνότητα. Έξω έχει φασαρία, εδώ μέσα έχει Cave FM.", "Static"),
            stinger("108.8 Underground. Καμία άδεια, κανένα φίλτρο, μόνο σήμα.", "Vex"),
            stinger("Deep underground, zero signal loss. You're locked into Cave FM — 108.8.", "Vex"),
            stinger("Εδώ τα φώτα κόβονται και ο ήχος μένει. Cave FM.", "Echo"),
            stinger("Στην επιφάνεια είν' για τουρίστες. Στο υπόγειο είν' για εσάς.", "Static"),
            stinger("Cave FM — όπου το σήμα βγαίνει από τις ρωγμές του βράχου.", "Echo"),
            stinger("Δύο κύματα, μία συχνότητα, μηδέν ύπνος. Cave FM.", "Vex"),
            stinger("Από την κρυφή σύρραξη των ασυνήθιστων συχνοτήτων: Cave FM.", "Echo"),
            stinger("Κανένας αλγόριθμος δεν σε οδήγησε εδώ. Εσύ διάλεξες το υπόγειο.", "Static"),
            stinger("Cave FM 108.8 — το ραδιόφωνο που δεν σταματά ποτέ.", "Vex"),
            stinger("Σκιά, σήμα και σιγή ανάμεσα στα τραγούδια. Cave FM.", "Echo"),
            stinger("Η πόλη ξυπνάει πάνω, εμείς ξυπνάμε κάτω. Καλημέρα από το υπόγειο.", "Static"),
            stinger("Από το μεσονύκτιο ως τα μεσάνυχτα, το σήμα δεν κόβεται. Cave FM.", "Vex"),
            stinger("Ακούγεται από όπου δεν υπάρχει φως. Cave FM — 108.8 Underground.", "Echo"),
        ).mapIndexed { i, s -> s.copy(id = i + 1L) }

    /** 10 satirical GTA-style parody comedy skits (15-25s). */
    val parodySkits: List<PrebuiltScript> =
        listOf(
            skit(
                "CaveFuel",
                "Απαγορεύτηκε σε 12 χώρες, πήρε έγκριση στο -2 του Πειραιά. Ένα κουτάκι και ακούς τα χρώματα. CaveFuel — γιατί ο ύπνος είναι για τους NPCs.",
            ),
            skit(
                "Υπόγειο Service & Κάρτες Γραφικών «Ο Μάκης»",
                "Δεν κόβουμε απόδειξη, κόβουμε ανάσες. Φέρε την κάρτα που μυρίζει καμένο πλαστικό και θα σου δώσουμε ζωή 60 καρέ. Ο Μάκης, υπόγειο όροφο, πόρτα αριστερά.",
            ),
            skit(
                "BunkerBnB",
                "Διαμέρισμα 42 τετραγωνικών, χωρίς παράθυρα, με θέα τον φωταγωγό. Πρωινό: τυρόπιτα και σκόνη. Βραβεύτηκε «καλύτερο υπόγειο» από τον εαυτό μου.",
            ),
            skit(
                "Anti-Small-Talk Noise Canceling",
                "Το καινούριο ακουστικό που κόβει ό,τι ρωτά «και εσύ πώς πάει;». Ενεργοποίηση με δύο χτυπήματα. Απενεργοποίηση: όχι.",
            ),
            skit(
                "Νυχτερινή Κλήση — Γραμμή 2",
                "DJ: Καλημέρα, Γραμμή 2. CALLER: Κώστας από Περιστέρι, ρώταγα αν παίζει κάτι για ύπνο. DJ: Ο ύπνος είναι προαιρετικός. CALLER: Τότε καλύτερα αυτό.",
                twoSpeaker = true,
            ),
            skit(
                "Υπόγειο Βενζινάδικο 24/7",
                "Βενζίνη, καφές και κακά όνειρα. Ο υπάλληλος δεν σε ρωτά «γεμάτο ή λίγα;». Εδώ ρωτάει «πόσο χρόνο έχεις;».",
            ),
            skit(
                "Καιρός στο Underground",
                "Σήμερα στην Αθήνα: αίθριος, 42 βαθμοί, υγρασία 110%. Στην πόλη: συννεφιά. Στο υπόγειο: πάντα βροχή από ηχεία.",
            ),
            skit(
                "Αστυνομικός Τροχαίας Υπογείου",
                "Σταματήστε εκεί! Έχετε φανάρια; Όχι; Τότε πώς περάσατε; Εισιτήριο: μία ιστορία για τον κύριο που νόμιζε ότι έχει έξοδο.",
            ),
            skit(
                "Πειρατές του 108.8",
                "Οι πειρατές δεν πέθαναν, απλώς άλλαξαν τη συχνότητα. Αν ακούς κι εσύ κύματα που δεν υπάρχουν, αυτό είναι το πλοίο μας.",
            ),
            skit(
                "Νυχτερινός Caller — Γραμμή 3",
                "DJ: Γραμμή 3, ακούω. CALLER: Θέλω ένα τραγούδι για τον πρώην μου. DJ: Έχεις ένα. CALLER: Πολύ; DJ: Όσο ακριβώς χρειάζεται.",
                twoSpeaker = true,
            ),
        ).mapIndexed { i, s -> s.copy(id = 100L + i) }

    /** 10 offline emergency clips — timeless, non-time-specific DJ breaks. */
    val offlineFallbacks: List<PrebuiltScript> =
        listOf(
            fallback("Καλώς ήρθατε στο υπόγειο. Το σήμα είναι εδώ, εμείς εδώ. Καλή ακρόαση."),
            fallback("Συνεχίζουμε με μουσική από το βάθος. Cave FM, 108.8."),
            fallback("Εδώ τα ραδιόφωνα σταματούν και αρχίζει η μουσική."),
            fallback("Μένουμε στο ίδιο κύμα. Το υπόγειο δεν κλείνει ποτέ."),
            fallback("Αυτό είναι το όνειρο: φθηνό ραδιόφωνο, ακριβό σήμα."),
            fallback("Στην πόλη βρέχει, εδώ μέσα στρίβει ο ενισχυτής. Καλή διασκέδαση."),
            fallback("Δεν έχουμε διαφημίσεις, έχουμε μόνο εσάς και τη συχνότητα."),
            fallback("Το υπόγειο είναι ζωντανό. Αν το ακούς, είσαι μέσα."),
            fallback("Κρατήστε το χέρι στην κεραία. Επόμενα: άγνωστοι ήχοι."),
            fallback("Cave FM. Όσο υπάρχει ρεύμα, υπάρχει και ήχος."),
        ).mapIndexed { i, s -> s.copy(id = 200L + i) }

    private fun stinger(
        text: String,
        persona: String,
    ) = PrebuiltScript(
        segmentType = SegmentType.STINGER,
        title = "Stinger — $persona",
        text = text,
        personaName = persona,
        fxPreset = FxPreset.STINGER_CAVE_FX,
    )

    private fun skit(
        title: String,
        text: String,
        twoSpeaker: Boolean = false,
    ) = PrebuiltScript(
        segmentType = SegmentType.PARODY_SKIT,
        title = title,
        text = text,
        twoSpeaker = twoSpeaker,
        callerVoiceName = if (twoSpeaker) "Kore" else null,
    )

    private fun fallback(text: String) =
        PrebuiltScript(
            segmentType = SegmentType.OFFLINE_FALLBACK,
            title = "Fallback",
            text = text,
        )
}
