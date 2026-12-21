package com.paddynet.app

/**
 * Real places a farmer can pick in Profile, so the dashboard gets clean, matching names.
 * Districts: Wikipedia "List of districts in Malaysia" (Perlis and the Federal Territories have no districts).
 * Granary areas (jelapang padi): the ten listed by the Department of Statistics Malaysia (DOSM) paddy statistics.
 * Names are stored as written here, so they must not be translated.
 */
object Places {

    /** State to its districts, in the usual order of states. */
    val districts: Map<String, List<String>> = linkedMapOf(
        "Johor" to listOf(
            "Batu Pahat", "Johor Bahru", "Kluang", "Kota Tinggi", "Kulai", "Mersing", "Muar", "Pontian",
            "Segamat", "Tangkak",
        ),
        "Kedah" to listOf(
            "Baling", "Bandar Baharu", "Kota Setar", "Kuala Muda", "Kubang Pasu", "Kulim", "Langkawi",
            "Padang Terap", "Pendang", "Pokok Sena", "Sik", "Yan",
        ),
        "Kelantan" to listOf(
            "Bachok", "Gua Musang", "Jeli", "Kota Bharu", "Kuala Krai", "Machang", "Pasir Mas", "Pasir Puteh",
            "Tanah Merah", "Tumpat",
        ),
        "Melaka" to listOf("Alor Gajah", "Jasin", "Melaka Tengah"),
        "Negeri Sembilan" to listOf("Jelebu", "Jempol", "Kuala Pilah", "Port Dickson", "Rembau", "Seremban", "Tampin"),
        "Pahang" to listOf(
            "Bentong", "Bera", "Cameron Highlands", "Jerantut", "Kuantan", "Lipis", "Maran", "Pekan", "Raub",
            "Rompin", "Temerloh",
        ),
        "Perak" to listOf(
            "Bagan Datuk", "Batang Padang", "Hilir Perak", "Hulu Perak", "Kampar", "Kerian", "Kinta",
            "Kuala Kangsar", "Larut, Matang dan Selama", "Manjung", "Muallim", "Perak Tengah",
        ),
        "Perlis" to listOf("Perlis"),
        "Pulau Pinang" to listOf(
            "Barat Daya", "Seberang Perai Selatan", "Seberang Perai Tengah", "Seberang Perai Utara", "Timur Laut",
        ),
        "Sabah" to listOf(
            "Beaufort", "Beluran", "Kalabakan", "Keningau", "Kinabatangan", "Kota Belud", "Kota Kinabalu",
            "Kota Marudu", "Kuala Penyu", "Kudat", "Kunak", "Lahad Datu", "Membakut", "Nabawan", "Paitan", "Papar",
            "Penampang", "Pitas", "Putatan", "Ranau", "Sandakan", "Semporna", "Sipitang", "Sook", "Tambunan",
            "Tawau", "Telupid", "Tenom", "Tongod", "Tuaran",
        ),
        "Sarawak" to listOf(
            "Asajaya", "Bau", "Belaga", "Beluru", "Betong", "Bintulu", "Bukit Mabong", "Dalat", "Daro", "Gedong",
            "Julau", "Kabong", "Kanowit", "Kapit", "Kuching", "Lawas", "Limbang", "Lingga", "Lubok Antu", "Lundu",
            "Marudi", "Matu", "Meradong", "Miri", "Mukah", "Pakan", "Pantu", "Pusa", "Samarahan", "Saratok",
            "Sarikei", "Sebauh", "Sebuyau", "Selangau", "Serian", "Siburan", "Sibu", "Simunjan", "Song",
            "Sri Aman", "Subis", "Tanjung Manis", "Tatau", "Tebedu", "Telang Usan",
        ),
        "Selangor" to listOf(
            "Gombak", "Hulu Langat", "Hulu Selangor", "Klang", "Kuala Langat", "Kuala Selangor", "Petaling",
            "Sabak Bernam", "Sepang",
        ),
        "Terengganu" to listOf(
            "Besut", "Dungun", "Hulu Terengganu", "Kemaman", "Kuala Nerus", "Kuala Terengganu", "Marang", "Setiu",
        ),
        "W.P. Kuala Lumpur" to listOf("Kuala Lumpur"),
        "W.P. Labuan" to listOf("Labuan"),
        "W.P. Putrajaya" to listOf("Putrajaya"),
    )

    /** One official granary area: [code] is what is saved and sent, [name] is shown. */
    class Granary(val code: String, val name: String, val states: List<String>)

    val granaries = listOf(
        Granary("MADA", "MADA (Muda)", listOf("Kedah", "Perlis")),
        Granary("KADA", "KADA (Kemubu)", listOf("Kelantan")),
        Granary("IADA_KEMASIN_SEMERAK", "IADA Kemasin Semerak", listOf("Kelantan")),
        Granary("IADA_KERIAN", "IADA Kerian", listOf("Perak")),
        Granary("IADA_SEBERANG_PERAK", "IADA Seberang Perak", listOf("Perak")),
        Granary("IADA_BLS", "IADA Barat Laut Selangor", listOf("Selangor")),
        Granary("IADA_PULAU_PINANG", "IADA Pulau Pinang", listOf("Pulau Pinang")),
        Granary("KETARA", "KETARA (Terengganu Utara)", listOf("Terengganu")),
        Granary("IADA_PEKAN", "IADA Pekan", listOf("Pahang")),
        Granary("IADA_ROMPIN", "IADA Rompin", listOf("Pahang")),
    )

    val states: List<String> get() = districts.keys.toList()

    fun districtsOf(state: String?): List<String> = districts[state].orEmpty()

    fun granariesIn(state: String?): List<Granary> = granaries.filter { state in it.states }

    fun granary(code: String?): Granary? = granaries.firstOrNull { it.code == code }
}
