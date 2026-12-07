package com.notdxbi.dxbi.tv.lumen.live

import androidx.compose.runtime.Composable
import com.notdxbi.dxbi.tv.live.LiveOverlayActions
import com.notdxbi.dxbi.tv.live.LiveOverlayState
import com.notdxbi.dxbi.tv.lumenphone.live.PhoneLiveOverlay

/** Live TV's player controls (the shared LivePlayerActivity draws this): the phone's touch overlay, Lumen 2's own */
@Composable
fun LivePlayerOverlay(state: LiveOverlayState, actions: LiveOverlayActions) =
    PhoneLiveOverlay(state = state, actions = actions, onPip = {})  // (the small window for Live TV comes with the Live TV batch: PORTING.md)
