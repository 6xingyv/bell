// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

// foundation.audio's paired graph: 16,384 frames at 48 kHz (Engine.openSeparator) followed
// by the parallel stem lanes' 80 ms lookahead. The presentation clock still points at the
// previous graph (or is unavailable) until the new graph has emitted its first frame.
internal const val SEPARATED_GRAPH_LATENCY_MS = (16_384L * 1000 + 47_999) / 48_000 + 80
