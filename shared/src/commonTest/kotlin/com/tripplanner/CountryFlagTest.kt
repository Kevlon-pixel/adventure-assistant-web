package com.tripplanner

import com.tripplanner.ui.kit.flagResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CountryFlagTest {
    // Все коды стран из справочника сервера (GET /destinations/countries) на 27.12.2026.
    private val serverCodes = """
        AD AE AF AG AI AL AM AO AR AS AT AU AW AX AZ BA BB BD BE BF
        BG BH BI BJ BL BM BN BO BQ BR BS BT BW BY BZ CA CC CD CF CG
        CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ
        EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH
        GI GL GM GN GP GQ GR GS GT GU GW GY HK HN HR HT HU ID IE IL
        IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW
        KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH
        MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF
        NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS
        PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL
        SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN
        TO TR TT TV TW TZ UA UG US UY UZ VA VC VE VG VI VN VU WF WS
        XK YE YT ZA ZM ZW
    """.split(Regex("\\s+")).filter { it.isNotEmpty() }

    // Страны справочника, для которых картинки в наборе нет. Сейчас есть для всех.
    private val withoutFlag = emptySet<String>()

    @Test
    fun everyServerCountryHasFlagOrIsListedAsException() {
        assertEquals(246, serverCodes.toSet().size)
        assertEquals(withoutFlag, serverCodes.filter { flagResource(it) == null }.toSet())
    }

    @Test
    fun codeCaseDoesNotMatter() {
        val flag = assertNotNull(flagResource("JP"))
        assertEquals(flag, flagResource("jp"))
        assertEquals(flag, flagResource("Jp"))
    }

    @Test
    fun missingOrUnknownCodeHasNoFlag() {
        // Крым и Севастополь приходят без страны; остальное — коды, которых в наборе нет.
        // Без картинки CountryFlag выходит до разметки: ничего не рисует и места не занимает.
        for (code in listOf(null, "", " ", "ZZ", "RUS")) assertNull(flagResource(code), "code=$code")
    }
}
