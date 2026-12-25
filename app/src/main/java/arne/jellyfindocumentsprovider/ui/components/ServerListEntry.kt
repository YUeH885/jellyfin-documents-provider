package arne.jellyfindocumentsprovider.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

data class ServerListEntryInfo(
    val id: Long,
    val name: String,
    val url: String,
    val itemCount: Long,
    val user: String,
    val libCount: Int
)

@Composable
fun ServerItem(
    info: ServerListEntryInfo,
    delete: () -> Unit = {},
    onClick: () -> Unit = {},
) {
    val density = LocalDensity.current
    val actionWidthPx = with(density) { 128.dp.toPx() }
    val dragState = remember { AnchoredDraggableState(initialValue = DragAnchor.Start) }
    SideEffect {
        dragState.updateAnchors(
            DraggableAnchors {
                DragAnchor.Start at 0f
                DragAnchor.End at -actionWidthPx
            }
        )
    }
    val flingBehavior = AnchoredDraggableDefaults.flingBehavior(
        state = dragState,
        positionalThreshold = { it * 0.3f },
    )
    val coroutineScope = rememberCoroutineScope()

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.matchParentSize(),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .width(128.dp)
                    .fillMaxHeight()
                    .background(color = MaterialTheme.colorScheme.error)
                    .clickable {
                        coroutineScope.launch {
                            dragState.snapTo(DragAnchor.Start)
                            delete()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.onError,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(x = dragState.requireOffset().roundToInt(), y = 0) }
                .anchoredDraggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    flingBehavior = flingBehavior,
                )
                .background(color = MaterialTheme.colorScheme.background)
                .clickable {
                    if (dragState.currentValue == DragAnchor.End) {
                        coroutineScope.launch { dragState.snapTo(DragAnchor.Start) }
                    } else {
                        onClick()
                    }
                }
        ) {
            Card(
                modifier = Modifier
                    .padding(8.dp)
                    .fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(
                    modifier = Modifier
                        .padding(8.dp)
                        .fillMaxWidth()
                ) {
                    Text(
                        "${info.name} (${info.user})",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        info.url,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("Library: ${info.libCount}")
                    Text("Items: ${info.itemCount}")
                }
            }
        }
    }
}

private enum class DragAnchor { Start, End }
