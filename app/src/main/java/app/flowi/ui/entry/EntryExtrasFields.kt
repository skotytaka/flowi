package app.flowi.ui.entry

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import app.flowi.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import app.flowi.ui.icons.FlowiIcons
import app.flowi.ui.components.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.data.place.PlaceResult
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.QuickTemplate
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.lock.rememberLockAwareLauncher
import app.flowi.ui.strings.t
import app.flowi.ui.tags.TagPicker
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kWarn
import app.flowi.ui.theme.otfColors
import kotlinx.coroutines.launch
import java.io.File

/**
 * The optional parts of an entry (tags, note, place, photo), folded behind
 * "More details" until one of them is used, so adding an entry stays quick.
 */
@Composable
fun EntryExtrasFields(
    value: EntryExtras, vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>,
    /** Builds a favourite from what is entered; null = no "save as favourite" here. */
    favourite: (() -> QuickTemplate)? = null,
    onChange: (EntryExtras) -> Unit,
) {
    var starred by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(value != EntryExtras()) }
    if (!open) {
        TextButton(onClick = { open = true }) {
            Text("+ " + t(tr, "more_details"), color = th.accent, fontWeight = FontWeight.SemiBold)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TagPicker(value.tags, vm, th, tr) { onChange(value.copy(tags = it)) }
        OutlinedTextField(
            value = value.note, onValueChange = { onChange(value.copy(note = it)) }, label = { Text(t(tr, "note")) },
            colors = otfColors(th), shape = RoundedCornerShape(12.dp), maxLines = 4, modifier = Modifier.fillMaxWidth()
        )
        PlaceField(value, vm, language, th, tr, onChange)
        PhotoField(value, vm, th, tr, onChange)
        if (favourite != null) TextButton(onClick = { vm.saveFavourite(favourite()); starred = true }, enabled = !starred) {
            Icon(FlowiIcons.Star, null, tint = if (starred) th.fg.copy(alpha = 0.6f) else th.accent, modifier = Modifier.padding(end = 6.dp).size(16.dp))
            Text(t(tr, if (starred) "favourite_saved" else "favourite_save"), color = if (starred) th.fg.copy(alpha = 0.6f) else th.accent)
        }
    }
}

/** Typed by hand, or filled in from one approximate position when the user asks. */
@Composable
private fun PlaceField(
    value: EntryExtras, vm: BudgetViewModel, language: String, th: AppThemeData, tr: Map<String, String>, onChange: (EntryExtras) -> Unit,
) {
    val now by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var explain by remember { mutableStateOf(false) }

    fun locate() {
        busy = true
        message = null
        scope.launch {
            when (val r = vm.places.find(language)) {
                is PlaceResult.Found -> change(now.copy(place = r.text))
                PlaceResult.NoFix -> message = "place_no_fix"
                PlaceResult.NoName -> message = "place_no_name"
            }
            busy = false
        }
    }
    val permission = rememberLockAwareLauncher(ActivityResultContracts.RequestPermission()) { ok -> if (ok) locate() else message = "place_denied" }
    fun start() { if (vm.places.allowed()) locate() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }

    OutlinedTextField(
        value = value.place, onValueChange = { onChange(value.copy(place = it)); message = null }, label = { Text(t(tr, "place")) },
        singleLine = true, colors = otfColors(th), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
    )
    TextButton(enabled = !busy, onClick = { scope.launch { if (vm.placeNoteSeen()) start() else explain = true } }) {
        Text(t(tr, if (busy) "place_searching" else "place_current"), color = if (busy) th.fg.copy(alpha = 0.6f) else th.accent)
    }
    message?.let { Text(t(tr, it), color = kWarn, fontSize = 12.sp, lineHeight = 16.sp) }
    if (explain) AlertDialog(
        onDismissRequest = { explain = false },
        text = { Text(t(tr, "place_note"), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp) },
        confirmButton = {
            TextButton(onClick = { explain = false; vm.markPlaceNoteSeen(); start() }) {
                Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = { explain = false }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}

@Composable
private fun rememberPhoto(vm: BudgetViewModel, name: String, side: Int) =
    // null while loading, false when the file is not on this phone
    produceState<Any?>(null, name) { value = if (name.isEmpty()) null else vm.photos.load(name, side) ?: false }

/** Take a photo with the phone's camera app, or pick one. The copy is made smaller and carries no location or camera data. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoField(value: EntryExtras, vm: BudgetViewModel, th: AppThemeData, tr: Map<String, String>, onChange: (EntryExtras) -> Unit) {
    val now by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val scope = rememberCoroutineScope()
    val hasCamera = remember { vm.photos.hasCameraApp() }
    // survives the app being closed while the camera is open
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    fun take(name: String?) { if (name == null) failed = true else { failed = false; change(now.copy(photoPath = name)) } }

    val camera = rememberLockAwareLauncher(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraFile?.let { File(it) }
        cameraFile = null
        if (ok && f != null) scope.launch { take(vm.photos.importFrom(f)) } else f?.delete()
    }
    val picker = rememberLockAwareLauncher(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { take(vm.photos.importFrom(uri)) }
    }

    val photo by rememberPhoto(vm, value.photoPath, 400)
    (photo as? Bitmap)?.let { b ->
        Image(
            b.asImageBitmap(), t(tr, "photo"), contentScale = ContentScale.Crop,
            modifier = Modifier.size(110.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = t(tr, "photo_open")) { full = true }
        )
    }
    if (photo == false) Text(t(tr, "photo_missing"), color = th.fg.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 16.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hasCamera) TextButton(onClick = {
            val f = vm.photos.newCameraFile()
            cameraFile = f.path
            runCatching { camera.launch(vm.photos.uriFor(f)) }.onFailure { failed = true }
        }) { Text(t(tr, "photo_take"), color = th.accent) }
        TextButton(onClick = {
            runCatching { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { failed = true }
        }) { Text(t(tr, "photo_pick"), color = th.accent) }
        if (value.photoPath.isNotEmpty()) TextButton(onClick = { onChange(value.copy(photoPath = "")) }) {
            Text(t(tr, "photo_remove"), color = th.fg.copy(alpha = 0.65f))
        }
    }
    if (failed) Text(t(tr, "photo_failed"), color = kWarn, fontSize = 12.sp, lineHeight = 16.sp)

    if (full) {
        val big by rememberPhoto(vm, value.photoPath, 1600)
        AlertDialog(
            onDismissRequest = { full = false },
            text = {
                (big as? Bitmap)?.let {
                    Image(it.asImageBitmap(), t(tr, "photo"), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp))
                }
            },
            confirmButton = { TextButton(onClick = { full = false }) { Text(t(tr, "ok"), color = th.accent, fontWeight = FontWeight.SemiBold) } },
            containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
        )
    }
}
