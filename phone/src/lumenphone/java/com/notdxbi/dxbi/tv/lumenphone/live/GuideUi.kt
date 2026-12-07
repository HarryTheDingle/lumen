package com.notdxbi.dxbi.tv.lumenphone.live

import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme

/** What the programme sheet is open on */
internal data class Picked(val channel: CanonicalChannel, val programme: EpgProgramme?)
