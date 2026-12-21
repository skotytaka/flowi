package app.flowi.ui.components

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.window.DialogProperties

/**
 * Material's dialog that stays above the keyboard: it takes the space between
 * the status bar and the keyboard, so OK and Cancel can always be reached and
 * long contents scroll. Used for every dialog in the app.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    properties: DialogProperties = DialogProperties(),
) = androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismissRequest, confirmButton = confirmButton, modifier = Modifier.safeDrawingPadding().then(modifier),
    dismissButton = dismissButton, title = title, text = text, shape = shape, containerColor = containerColor,
    properties = DialogProperties(
        dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = properties.dismissOnClickOutside,
        securePolicy = properties.securePolicy, usePlatformDefaultWidth = properties.usePlatformDefaultWidth, decorFitsSystemWindows = false,
    ),
)
