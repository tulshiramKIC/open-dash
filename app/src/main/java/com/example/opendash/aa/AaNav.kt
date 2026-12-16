package com.example.opendash.aa

import com.example.opendash.dash.nav.ManeuverType

/**
 * Turn-by-turn guidance from Android Auto's navigation status channel (the "instrument cluster" feed a car
 * gets for its own display). OpenDash draws its own compact turn card from it.
 *
 * Wire facts (message ids, field numbers) are the public Android Auto protocol as documented by the
 * head unit projects; this parser is our own.
 */
class AaNav {
    @Volatile var active = false
    @Volatile var rerouting = false
    /** NavigationManeuver.NavigationType wire number; -1 unknown. */
    @Volatile var maneuver = -1
    @Volatile var roundaboutExit = 0
    @Volatile var road = ""
    @Volatile var distanceMeters = -1
    /** Android Auto's own formatted distance ("950", "1.2") and unit, when it sends them. */
    @Volatile var distanceText = ""
    @Volatile var distanceUnit = 0
    /** Distance left to the destination, metres; -1 unknown. */
    @Volatile var remainingMeters = -1
    @Volatile var updatedAt = 0L

    fun clear() {
        active = false; rerouting = false; maneuver = -1; roundaboutExit = 0; road = ""
        distanceMeters = -1; distanceText = ""; distanceUnit = 0; remainingMeters = -1
    }

    /** Applies one message of the navigation channel. Returns false for ids it does not know. */
    fun apply(id: Int, pb: PbMsg): Boolean {
        when (id) {
            CLUSTER_START, CLUSTER_STOP -> clear()
            STATUS -> when (pb.int(1)) {
                1 -> { active = true; rerouting = false }
                3 -> { active = true; rerouting = true }
                else -> clear()
            }
            // Older phones: next turn + distance events.
            NEXT_TURN -> {
                active = true
                maneuver = legacyToManeuver(pb.int(3), pb.int(2, 3))
                roundaboutExit = pb.int(5)
                pb.str(1).takeIf { it.isNotBlank() }?.let { road = it }
            }
            NEXT_TURN_DISTANCE -> {
                active = true
                distanceMeters = pb.int(1, -1)
                distanceText = ""
            }
            // Newer phones (protocol 1.7): full state + current position.
            STATE -> {
                val step = pb.msgs(1).firstOrNull() ?: return true
                active = true
                step.msg(1)?.let { m -> maneuver = m.int(1, -1); roundaboutExit = m.int(2) }
                val name = step.msg(2)?.str(1).orEmpty().ifBlank {
                    step.msg(4)?.str(1).orEmpty()
                }
                if (name.isNotBlank()) road = name
            }
            POSITION -> {
                active = true
                pb.msg(1)?.msg(1)?.let { d ->
                    distanceMeters = d.int(1, distanceMeters)
                    distanceText = d.str(2)
                    distanceUnit = d.int(3)
                }
                // 2: destination distances → 1: distance → 1: metres
                pb.msgs(2).firstOrNull()?.msg(1)?.let { remainingMeters = it.int(1, remainingMeters) }
            }
            else -> return false
        }
        updatedAt = System.currentTimeMillis()
        return true
    }

    /** "950 m", "1.2 km": Android Auto's own text when it sent one, else from the metres. */
    fun distanceLabel(): String {
        if (distanceText.isNotBlank()) {
            val unit = when (distanceUnit) { 1 -> "m"; 2, 3 -> "km"; 4, 5 -> "mi"; 6 -> "ft"; 7 -> "yd"; else -> "" }
            return if (unit.isEmpty()) distanceText else "$distanceText $unit"
        }
        val m = distanceMeters
        return when {
            m < 0 -> ""
            m < 100 -> "${(m / 10) * 10} m"
            m < 1000 -> "${(m / 50) * 50} m"
            m < 10_000 -> "%.1f km".format(m / 1000f)
            else -> "${m / 1000} km"
        }
    }

    companion object {
        const val CLUSTER_START = 0x8001
        const val CLUSTER_STOP = 0x8002
        const val STATUS = 0x8003
        const val NEXT_TURN = 0x8004
        const val NEXT_TURN_DISTANCE = 0x8005
        const val STATE = 0x8006
        const val POSITION = 0x8007

        // NavigationType numbers used by the card.
        const val DEPART = 1
        const val NAME_CHANGE = 2
        const val KEEP_LEFT = 3
        const val KEEP_RIGHT = 4
        const val STRAIGHT = 36
        const val DESTINATION = 39

        /** Old NextTurnDetail (event + side) → the newer NavigationType number. */
        fun legacyToManeuver(event: Int, side: Int): Int {
            val left = side == 1
            return when (event) {
                1 -> DEPART
                2 -> NAME_CHANGE
                3 -> if (left) 5 else 6          // slight
                4 -> if (left) 7 else 8          // normal
                5 -> if (left) 9 else 10         // sharp
                6 -> if (left) 11 else 12        // u-turn
                7 -> if (left) 15 else 16        // on ramp
                8 -> if (left) 23 else 24        // off ramp
                9 -> if (left) 25 else 26        // fork
                10 -> if (left) 27 else 28       // merge
                11 -> 30
                12 -> 31
                13 -> if (left) 32 else 34
                14 -> STRAIGHT
                16 -> 37
                17 -> 38
                18 -> DESTINATION
                else -> -1
            }
        }

        /**
         * The arrow's direction in degrees for a maneuver (0 = ahead, negative = left), or null for the shapes
         * drawn differently (u-turn, roundabout, destination).
         */
        fun angle(type: Int): Float? = when (type) {
            DEPART, NAME_CHANGE, STRAIGHT, 40 -> 0f
            KEEP_LEFT, 5, 13, 21, 25, 27 -> -40f
            KEEP_RIGHT, 6, 14, 22, 26, 28 -> 40f
            7, 15, 23, 41 -> -90f
            8, 16, 24, 42 -> 90f
            9, 17 -> -135f
            10, 18 -> 135f
            29 -> 0f
            else -> null
        }

        /** Android Auto's maneuver → OpenDash's turn type (for the dash's own turn-circle icon). */
        fun toManeuverType(type: Int): ManeuverType? {
            return when {
                type < 0 -> null
                isDestination(type) || type in 40..42 -> ManeuverType.ARRIVE
                isRoundabout(type) -> ManeuverType.ROUNDABOUT
                isUTurn(type) -> ManeuverType.UTURN
                type == DEPART -> ManeuverType.DEPART
                else -> when (angle(type)) {
                    -40f -> ManeuverType.SLIGHT_LEFT; 40f -> ManeuverType.SLIGHT_RIGHT
                    -90f -> ManeuverType.TURN_LEFT; 90f -> ManeuverType.TURN_RIGHT
                    -135f -> ManeuverType.SHARP_LEFT; 135f -> ManeuverType.SHARP_RIGHT
                    else -> ManeuverType.CONTINUE
                }
            }
        }

        fun isUTurn(type: Int) = type == 11 || type == 12 || type == 19 || type == 20
        fun isUTurnLeft(type: Int) = type == 11 || type == 19
        fun isRoundabout(type: Int) = type in 30..35
        fun isDestination(type: Int) = type == DESTINATION
    }
}
