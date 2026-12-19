package com.notdxbi.dxbi.tv.lumen

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.notdxbi.dxbi.tv.phone.FestiveGold

// (the snow, lights, festive colours and Santa hats are shared with the phones: phone/FestiveDraw.kt)

/** The gold mark by a Christmas film or programme */
@Composable
fun GoldMark(size: Dp = 14.dp, modifier: Modifier = Modifier) {
    Icon(Icons.Rounded.AcUnit, contentDescription = "Christmas", tint = FestiveGold, modifier = modifier.size(size))
}

