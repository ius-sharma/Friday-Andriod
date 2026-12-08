package com.personal.friday

import android.content.Context

/**
 * Lines recorded once in Friday's own voice, so they sound natural and need no network.
 * The recordings are not in the repository. Lines without one are spoken by the phone's voice.
 * A line must match what Friday says letter for letter.
 */
internal object VoiceLines {

    /** The recordings in this build, by line. They are looked up by name because they may be missing. */
    fun find(context: Context): Map<String, Int> = RECORDINGS
        .mapValues { (_, name) -> context.resources.getIdentifier(name, "raw", context.packageName) }
        .filterValues { it != 0 }

    private val RECORDINGS = mapOf(
        "Yes Sir?" to "voice_yes_sir",
        "Bhej diya, Sir." to "voice_bhej_diya_sir",
        "Theek hai Sir." to "voice_theek_hai_sir",
        "Theek hai Sir, nahi bheja." to "voice_theek_hai_sir_nahi_bheja",
        "Theek hai Sir, rehne deti hoon." to "voice_theek_hai_sir_rehne_deti_hoon",
        "Theek hai Sir, call nahi kar rahi." to "voice_theek_hai_sir_call_nahi_kar_rahi",
        "Likh diya Sir." to "voice_likh_diya_sir",
        "Yaad rakh liya, Sir." to "voice_yaad_rakh_liya_sir",
        "Kaam ki list me daal diya, Sir." to "voice_kaam_ki_list_me_daal_diya_sir",
        "Badhiya Sir, list se hata diya." to "voice_badhiya_sir_list_se_hata_diya",
        "Bhool gayi, Sir." to "voice_bhool_gayi_sir",
        "Sir, pehle phone unlock kijiye." to "voice_sir_pehle_phone_unlock_kijiye",
        "Sir, kaun? Naam ke saath boliye." to "voice_sir_kaun_naam_ke_saath_boliye",
        "Sir, kuch miss nahi hua. Sab clear hai." to "voice_sir_kuch_miss_nahi_hua_sab_clear_hai",
        "Edith active, Sir." to "voice_edith_active_sir",
        "Edith paused, Sir." to "voice_edith_paused_sir",
        "Music paused, Sir." to "voice_music_paused_sir",
        "Resuming playback, Sir." to "voice_resuming_playback_sir",
        "Skipping to next track, Sir." to "voice_skipping_to_next_track_sir",
        "Playing previous track, Sir." to "voice_playing_previous_track_sir",
        "Opening camera now, Sir." to "voice_opening_camera_now_sir",
        "Opening Settings now, Sir." to "voice_opening_settings_now_sir",
        "Opening Calculator, Sir." to "voice_opening_calculator_sir",
        "Opening Clock now, Sir." to "voice_opening_clock_now_sir",
        "Opening Dialer, Sir." to "voice_opening_dialer_sir",
        "Opening WhatsApp, Sir." to "voice_opening_whatsapp_sir",
        "Opening music, Sir." to "voice_opening_music_sir",
        "Displaying your alarms, Sir." to "voice_displaying_your_alarms_sir",
        "Call pick kar liya hai, Sir." to "voice_call_pick_kar_liya_hai_sir",
        "Call disconnect kar diya hai, Sir." to "voice_call_disconnect_kar_diya_hai_sir",
        "Speakerphone on kar diya hai, Sir." to "voice_speakerphone_on_kar_diya_hai_sir",
        "Sir, ek unknown call aa raha hai. Kya main message pe baat kar lu?" to
            "voice_sir_ek_unknown_call_aa_raha_hai_kya_main",
        "Sir, koi missed call nahi hai." to "voice_sir_koi_missed_call_nahi_hai",
        "Sir, abhi koi call nahi aa raha." to "voice_sir_abhi_koi_call_nahi_aa_raha",
        "Sir, call nahi lag payi." to "voice_sir_call_nahi_lag_payi",
        "Theek hai Sir, phone unlock karte hi message bhej dungi." to "voice_theek_hai_sir_phone_unlock_karte_hi_mess",
        "Sir, group me main khud baat nahi karti." to "voice_sir_group_me_main_khud_baat_nahi_karti",
        "Sir, message nahi gaya. App khol ke bhej dijiye." to "voice_sir_message_nahi_gaya_app_khol_ke_bhej_d",
        "Sir, message khud nahi ja paya. Chat khuli ho to send aap daba dijiye." to
            "voice_sir_message_khud_nahi_ja_paya_chat_khuli",
        "Sir, 15 minute ka snooze set kar diya hai." to "voice_sir_15_minute_ka_snooze_set_kar_diya_hai",
        "Sir, focus mode chalu nahi hai." to "voice_sir_focus_mode_chalu_nahi_hai",
        "Sir, detox unlock kar diya hai." to "voice_sir_detox_unlock_kar_diya_hai",
        "Sir, detox abhi band hai." to "voice_sir_detox_abhi_band_hai",
        "Sir, koi kaam baaki nahi hai." to "voice_sir_koi_kaam_baaki_nahi_hai",
        "Sir, abhi kuch yaad nahi rakhwaya hai." to "voice_sir_abhi_kuch_yaad_nahi_rakhwaya_hai",
        "Sir, ye save nahi ho paya." to "voice_sir_ye_save_nahi_ho_paya",
        "Sir, ye kaam list me nahi mila." to "voice_sir_ye_kaam_list_me_nahi_mila",
        "Sir, aaj koi lecture nahi hai." to "voice_sir_aaj_koi_lecture_nahi_hai",
        "Sir, kal koi lecture nahi hai." to "voice_sir_kal_koi_lecture_nahi_hai",
        "Theek hai Sir, aaj lecture ki yaad nahi dilaungi." to "voice_theek_hai_sir_aaj_lecture_ki_yaad_nahi_d",
        "Sir, response process nahi ho paya. Ek baar dubara try kijiye." to "voice_sir_response_process_nahi_ho_paya_ek_baa",
        "Sir, ye private screen hai. Isko main Gemini ko nahi bhejungi." to "voice_sir_ye_private_screen_hai_isko_main_gemi",
        "Good morning Sir! Subah ke 7 baj chuke hain, breakfast ready kar lijiye. Aaj ke missions lambe hain, Arc Reactor ko full fuel chahiye." to
            "voice_meal_01",
        "Sir, subah ke 7 baj gaye hain. Nashta skip karna Stark protocol ke khilaf hai. Fresh breakfast le lijiye Sir." to
            "voice_meal_02",
        "Sir, systems online hain aur subah ka energy level replenish hone ka time aa gaya hai. Chaliye, healthy breakfast kar lijiye." to
            "voice_meal_03",
        "Morning Sir! 7 AM reached. Coding aur work sprint start karne se pehle solid breakfast zaroori hai. Core vitals 100% honi chahiye." to
            "voice_meal_04",
        "Sir, 7 AM breakfast protocol initiated! Thoda fresh fruit ya healthy nashta le lijiye, taaki pure din peak focus rahe." to
            "voice_meal_05",
        "Sir, aapka assistant Friday yaad dila rahi hai, subah ka nashta sabse zaroori meal hai. Please 7 baje breakfast kar lijiye Sir." to
            "voice_meal_06",
        "Good morning Sir! Dimag aur body dono ko high performance fuel chahiye. Chaliye, aaram se nashta kijiye." to
            "voice_meal_07",
        "Sir, subah ki chai aur nashta table par invite kar raha hai. 10 minute ka breakfast break lijiye Sir." to
            "voice_meal_08",
        "Sir, subah ke 8 baj chuke hain. Umeed hai aapne nashta kar liya hoga. Agar abhi tak nahi kiya, toh please thoda breakfast zaroor le lijiye Sir." to
            "voice_meal_09",
        "Sir, 8 AM follow-up check! Umeed hai aapka morning breakfast complete ho gaya hoga. Healthy nashte ke bina kaam start mat kijiye Sir." to
            "voice_meal_10",
        "Sir, Friday morning check-in: 8 baj gaye hain, umeed hai aapne nashta finish kar liya hoga? Vitals peak par hone chahiye." to
            "voice_meal_11",
        "Sir, subah ka 8 baj chuka hai. Hope aapne breakfast skip nahi kiya aur acche se nashta kar liya hoga Sir." to
            "voice_meal_12",
        "Sir, 8 AM status verification: Umeed hai aapne swadisht nashta kar liya hoga. Ab fresh energy ke sath aaj ke goals target karte hain Sir." to
            "voice_meal_13",
        "Sir, morning follow-up! Umeed hai breakfast done hai Sir. Agar bacha hai toh 5 minute me finish kar lijiye taaki energy bani rahe." to
            "voice_meal_14",
        "Sir, dopahar ke 1:30 baj gaye hain. Dopahar ka lunch protocol initiate ho chuka hai. Screen chhodkar khana kha lijiye." to
            "voice_meal_15",
        "Sir, kafi der se focus mode me hain. Brain CPU ko cooling aur lunch fuel ki zaroorat hai. Chaliye lunch karte hain Sir." to
            "voice_meal_16",
        "Sir, dopahar ka khana ready hoga. Kaam pause kijiye aur aaram se lunch enjoy kijiye. Friday baki sab sambhal legi." to
            "voice_meal_17",
        "Sir, Stark Industries rule number one: No coding on an empty stomach! Dopahar ka lunch complete kar lijiye Sir." to
            "voice_meal_18",
        "Sir, 1:30 PM reached. Energy levels dip hone se pehle balanced lunch le lijiye. Health comes first Sir." to
            "voice_meal_19",
        "Sir, dopahar ki bhook lag rahi hogi. Screen se nazar hatayein aur pet puja kar lijiye. Chaliye lunch time!" to
            "voice_meal_20",
        "Sir, Bio-Fuel replenishment zaroori hai. Dopahar ka swadisht khana kijiye aur recharge ho jaiye." to "voice_meal_21",
        "Sir, dopahar ka lunch time ho gaya hai. 15 minute ka proper meal break lijiye, productivity double ho jayegi Sir." to
            "voice_meal_22",
        "Sir, shaam ke 5:30 baj gaye hain. Shaam ki kadak chai aur light snacks ka perfect waqt hai Sir." to "voice_meal_23",
        "Sir, shaam ki battery down hone se pehle thoda chai ya coffee aur snacks le lijiye. Quick energy booster chahiye Sir." to
            "voice_meal_24",
        "Sir, shaam ka break interval active hai. Screen se stretch lijiye aur kuch fresh snacks kha lijiye." to
            "voice_meal_25",
        "Sir, continuous focus ke baad 10 minute ka chai aur snacks interval banta hai. Friday recommends a quick recharge!" to
            "voice_meal_26",
        "Sir, shaam ho chuki hai. Thoda refresh ho jaiye, chai ya healthy snack le lijiye taaki evening sprint smooth rahe." to
            "voice_meal_27",
        "Sir, shaam ke snacks ka time! Ek garam cup chai aur snacks ke sath thoda fresh air le lijiye Sir." to "voice_meal_28",
        "Sir, afternoon se non-stop active hain aap. 5:30 baj chuke hain, snacks break lena mandatory hai Sir." to
            "voice_meal_29",
        "Sir, shaam ke 7:30 baj chuke hain. Early dinner protocol active hai! Kaam wrap up kijiye aur aaram se dinner kar lijiye." to
            "voice_meal_30",
        "Sir, 7:30 PM is ideal for dinner. Pure din ki mehnat ke baad body ko early dinner aur digestion relaxation chahiye." to
            "voice_meal_31",
        "Sir, late night dinner health ke liye accha nahi hota. 7:30 baje aaram se swadisht khana kha lijiye Sir." to
            "voice_meal_32",
        "Sir, systems winding down. Kaam safe state me save kijiye, ab dinner table par shift hone ka order hai Sir!" to
            "voice_meal_33",
        "Sir, 7:30 PM reached. Raat ka khana skip mat kijiye. Delicious dinner ke sath full recharge ho jaiye Sir." to
            "voice_meal_34",
        "Sir, Friday calling for Dinner! 7:30 baj gaye hain. Coding window minimize kijiye aur poshtik dinner kar lijiye Sir." to
            "voice_meal_35",
        "Sir, early dinner best habit hai. Chaliye, parivar ke sath baithein aur sukoon se 7:30 baje dinner enjoy karein." to
            "voice_meal_36",
        "Great Sir! Core fuel replenished. Back to peak focus." to "voice_meal_done"
    )
}
