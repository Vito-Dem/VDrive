package it.vdrive.app.ui

import androidx.compose.ui.geometry.Offset

/** Dati inventati per valutare l'interfaccia. Nessun valore arriva dall'auto. */
data class SampleTrip(
    val id: Int,
    val day: String,
    val title: String,
    val km: Double,
    val minutes: Int,
    val averageKmh: Int,
    val maxKmh: Int,
    val litersPer100: Double,
    val idlePercent: Int,
    val route: List<Offset>,
    val speeds: List<Float>,
)

enum class FaultState(val label: String) {
    Active("Attivo"),
    Pending("In sospeso"),
    Past("Storico"),
}

data class SampleFault(val code: String, val title: String, val state: FaultState, val date: String)

data class SampleFuelEntry(val date: String, val liters: Double, val euro: Double, val odometerKm: Int)

object SampleData {
    private val urbanRoute = listOf(
        Offset(0.05f, 0.85f), Offset(0.18f, 0.72f), Offset(0.26f, 0.76f), Offset(0.38f, 0.56f),
        Offset(0.52f, 0.58f), Offset(0.60f, 0.38f), Offset(0.76f, 0.34f), Offset(0.93f, 0.12f),
    )
    private val highwayRoute = listOf(
        Offset(0.06f, 0.2f), Offset(0.22f, 0.26f), Offset(0.40f, 0.42f), Offset(0.58f, 0.46f),
        Offset(0.72f, 0.66f), Offset(0.94f, 0.82f),
    )

    val trips = listOf(
        SampleTrip(
            1, "Oggi", "Percorso di esempio", 18.4, 26, 42, 88, 5.8, 12, urbanRoute,
            listOf(0f, 22f, 35f, 18f, 44f, 62f, 70f, 88f, 64f, 48f, 30f, 12f, 0f),
        ),
        SampleTrip(
            2, "Ieri", "Tratto extraurbano", 64.2, 47, 82, 128, 4.7, 4, highwayRoute,
            listOf(0f, 40f, 72f, 96f, 118f, 128f, 122f, 116f, 124f, 104f, 76f, 34f, 0f),
        ),
        SampleTrip(
            3, "Ieri", "Giro breve", 5.3, 14, 23, 51, 7.4, 26, urbanRoute,
            listOf(0f, 18f, 30f, 12f, 0f, 21f, 38f, 51f, 26f, 8f, 0f),
        ),
    )

    val monthlyConsumption = listOf(
        "Giu" to 5.4f, "Lug" to 5.1f, "Ago" to 4.9f, "Set" to 5.2f, "Ott" to 5.5f, "Nov" to 5.3f,
    )

    val faults = listOf(
        SampleFault("P0000", "Esempio di errore in sospeso", FaultState.Pending, "28 ott"),
        SampleFault("P0000", "Esempio di errore già risolto", FaultState.Past, "3 set"),
    )

    val fuel = listOf(
        SampleFuelEntry("29 ott", 42.6, 71.20, 201_480),
        SampleFuelEntry("8 ott", 38.2, 63.80, 200_730),
        SampleFuelEntry("19 set", 44.1, 73.10, 200_020),
    )
}
