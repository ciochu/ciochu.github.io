package pl.ciochu.treadcoach.domain.programs

import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.RepeatBlock
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram

/** Templates shipped with the app. Speeds are clamped to the machine range at run time. */
object BuiltInPrograms {

    private fun min(m: Int) = StepGoal.Duration(m * 60)
    private fun sec(s: Int) = StepGoal.Duration(s)
    private fun speed(kmh: Double) = StepTarget.Speed(kmh)

    val manual = WorkoutProgram(
        id = "builtin-manual",
        name = "Wolny trening",
        category = ProgramCategory.MANUAL,
        description = "Pełna kontrola prędkości na żywo.",
        blocks = listOf(ProgramStep("Wolny trening", StepKind.WALK, StepGoal.Open, StepTarget.Free)),
        isBuiltIn = true,
    )

    val walkingPad = WorkoutProgram(
        id = "builtin-walking-pad",
        name = "Marsz przy biurku",
        category = ProgramCategory.WALKING_PAD,
        description = "55 min łagodnego marszu 2,5–4,5 km/h z przypomnieniami o zmianie pozycji co 10 minut.",
        blocks = listOf(
            ProgramStep("Rozgrzewka", StepKind.WARMUP, min(3), speed(2.5)),
            RepeatBlock(
                times = 5,
                steps = listOf(
                    ProgramStep("Marsz", StepKind.WALK, min(5), speed(3.5)),
                    ProgramStep("Żwawy marsz", StepKind.WALK, min(3), speed(4.5)),
                    ProgramStep(
                        "Przerwa na pozycję", StepKind.RECOVERY, min(2), speed(3.0),
                        cue = "Zmień pozycję: wyprostuj plecy, rozluźnij ramiona i odsuń wzrok od ekranu.",
                    ),
                ),
            ),
            ProgramStep("Schłodzenie", StepKind.COOLDOWN, min(2), speed(2.5)),
        ),
        isBuiltIn = true,
    )

    val fatBurnSteady = WorkoutProgram(
        id = "builtin-fat-burn-steady",
        name = "Spalanie tłuszczu: równe tempo",
        category = ProgramCategory.FAT_BURN,
        description = "40 min, długi odcinek w strefie umiarkowanego wysiłku.",
        blocks = listOf(
            ProgramStep("Rozgrzewka", StepKind.WARMUP, min(5), speed(4.5)),
            ProgramStep("Równe tempo", StepKind.WORK, min(30), speed(6.0)),
            ProgramStep("Schłodzenie", StepKind.COOLDOWN, min(5), speed(4.5)),
        ),
        isBuiltIn = true,
    )

    val fatBurnPyramid = WorkoutProgram(
        id = "builtin-fat-burn-pyramid",
        name = "Spalanie tłuszczu: łagodna piramida",
        category = ProgramCategory.FAT_BURN,
        description = "35 min, tempo rośnie i spada co 5 minut (4,5 → 6,5 → 4,5 km/h).",
        blocks = listOf(4.5, 5.5, 6.0, 6.5, 6.0, 5.5, 4.5).mapIndexed { i, v ->
            val kind = when (i) {
                0 -> StepKind.WARMUP
                6 -> StepKind.COOLDOWN
                else -> StepKind.WORK
            }
            ProgramStep(if (i == 3) "Szczyt" else "Etap ${i + 1}", kind, min(5), speed(v))
        },
        isBuiltIn = true,
    )

    val hiit = WorkoutProgram(
        id = "builtin-hiit",
        name = "HIIT: marsz / bieg",
        category = ProgramCategory.HIIT,
        description = "25 min: 8 × (30 s biegu 10 km/h + 90 s marszu 5 km/h).",
        blocks = listOf(
            ProgramStep("Rozgrzewka", StepKind.WARMUP, min(5), speed(5.0)),
            RepeatBlock(
                times = 8,
                steps = listOf(
                    ProgramStep("Sprint", StepKind.RUN, sec(30), speed(10.0)),
                    ProgramStep("Marsz", StepKind.RECOVERY, sec(90), speed(5.0)),
                ),
            ),
            ProgramStep("Schłodzenie", StepKind.COOLDOWN, min(4), speed(4.5)),
        ),
        isBuiltIn = true,
    )

    val speedPyramid = WorkoutProgram(
        id = "builtin-speed-pyramid",
        name = "Piramida prędkości",
        category = ProgramCategory.PYRAMID,
        description = "24 min: od 6 do 10 km/h i z powrotem, co 2 minuty.",
        blocks = buildList {
            add(ProgramStep("Rozgrzewka", StepKind.WARMUP, min(3), speed(5.0)))
            listOf(6.0, 7.0, 8.0, 9.0, 10.0, 9.0, 8.0, 7.0, 6.0).forEach { v ->
                add(ProgramStep("%.0f km/h".format(v), if (v >= 9.0) StepKind.RUN else StepKind.WORK, min(2), speed(v)))
            }
            add(ProgramStep("Schłodzenie", StepKind.COOLDOWN, min(3), speed(5.0)))
        },
        isBuiltIn = true,
    )

    val hrZone2 = WorkoutProgram(
        id = "builtin-hr-zone-2",
        name = "Strefa tętna 2 (eksperymentalny)",
        category = ProgramCategory.HR_ZONE,
        description = "30 min. Prędkość korygowana co 20 s, by utrzymać tętno w strefie 2 (4–9 km/h). " +
            "Wymaga odczytu tętna.",
        blocks = listOf(
            ProgramStep("Rozgrzewka", StepKind.WARMUP, min(5), speed(5.0)),
            ProgramStep("Strefa 2", StepKind.WORK, min(20), StepTarget.HrZone(zone = 2, minKmh = 4.0, maxKmh = 9.0)),
            ProgramStep("Schłodzenie", StepKind.COOLDOWN, min(5), speed(4.5)),
        ),
        isBuiltIn = true,
    )

    val all: List<WorkoutProgram> = listOf(manual, walkingPad, fatBurnSteady, fatBurnPyramid, hiit, speedPyramid, hrZone2)

    fun byId(id: String): WorkoutProgram? = all.firstOrNull { it.id == id }
}
