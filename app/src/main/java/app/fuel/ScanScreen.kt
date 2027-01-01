package app.fuel

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@Composable
fun ScanScreen(settings: Settings, api: Api, onPick: ((String) -> Unit)? = null, onAdded: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    var paused by remember { mutableStateOf(false) }       // camera keeps running, but ignores codes while a result is shown
    var busy by remember { mutableStateOf(false) }
    var food by remember { mutableStateOf<Food?>(null) }
    var message by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun lookup(code: String) {
        if (busy || paused) return
        if (onPick != null) { paused = true; onPick(code); return }
        busy = true; paused = true; message = "Looking up $code…"
        scope.launch {
            try { food = api.barcode(code); message = "" }
            catch (e: NotFound) { message = "No product found for $code. Add it in the Diary tab (Create food), then scan again."; paused = false }
            catch (e: Exception) { message = "Lookup failed: ${e.message}"; paused = false }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (granted) CameraPreview(onCode = { lookup(it) })
            else Column(Modifier.align(Alignment.Center).padding(24.dp)) {
                Text("Camera permission is needed to scan barcodes.")
                Button(onClick = { ask.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            }
        }
        if (onPick != null) Text("Scan a food to use it on the page you came from.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        if (message.isNotEmpty()) Text(message, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(manual, { manual = it.filter(Char::isDigit) }, label = { Text("Or type the number") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { if (manual.length >= 6) lookup(manual) }), modifier = Modifier.weight(1f))
            Button(enabled = manual.length >= 6, onClick = { lookup(manual) }) { Text("Look up") }
        }
    }

    food?.let { f ->
        AddSheet(f, settings, api,
            onDismiss = { food = null; paused = false },
            onAdded = { food = null; paused = false; manual = ""; message = "Added ${f.name}"; onAdded() })
    }
}

@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)   // proxy.image
@Composable
fun CameraPreview(onCode: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E)
                .build(),
        )
    }
    val latest by rememberUpdatedState(onCode)
    DisposableEffect(Unit) { onDispose { executor.shutdown(); scanner.close() } }

    AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
        val view = PreviewView(c)
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            try {
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { proxy ->
                val media = proxy.image
                if (media == null) { proxy.close(); return@setAnalyzer }
                scanner.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
                    .addOnSuccessListener { codes -> codes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue?.let { v -> view.post { latest(v) } } }
                    .addOnCompleteListener { proxy.close() }
            }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) { android.widget.Toast.makeText(c, "Camera error: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }
        }, ContextCompat.getMainExecutor(c))
        view
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(food: Food, settings: Settings, api: Api, onDismiss: () -> Unit, onAdded: () -> Unit) {
    val servings = food.servings.ifEmpty { listOf(Serving("100 g", 100.0)) }
    var qty by remember { mutableStateOf("1") }
    var serving by remember { mutableStateOf(servings.first()) }
    var meal by remember { mutableStateOf(settings.meal) }
    var menu by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val q = qty.toDoubleOrNull() ?: 0.0
    fun v(k: String) = (food.per100[k] ?: 0.0) * q * serving.grams / 100.0

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(food.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (!food.brand.isNullOrBlank()) Text(food.brand)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(qty, { qty = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Amount") }, singleLine = true, modifier = Modifier.width(110.dp))
                ExposedDropdownMenuBox(menu, { menu = it }, Modifier.weight(1f)) {
                    OutlinedTextField(serving.label, {}, readOnly = true, label = { Text("Serving") }, modifier = Modifier.menuAnchor().fillMaxWidth(),
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(menu) })
                    ExposedDropdownMenu(menu, { menu = false }) {
                        servings.forEach { s -> DropdownMenuItem({ Text(s.label) }, { serving = s; menu = false }) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat("${v("kcal").roundToInt()}", "kcal"); Stat("%.1f".format(v("protein")), "protein")
                Stat("%.1f".format(v("carbs")), "carbs"); Stat("%.1f".format(v("fat")), "fat")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MEALS.forEach { m -> FilterChip(meal == m, { meal = m }, { Text(m) }) }
            }
            if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error)
            Button(enabled = q > 0 && !saving, onClick = {
                saving = true; settings.meal = meal
                scope.launch { try { api.add(food, meal, q, serving); onAdded() } catch (e: Exception) { err = "Couldn't save: ${e.message}"; saving = false } }
            }, modifier = Modifier.fillMaxWidth()) { Text("Add to $meal") }
        }
    }
}

@Composable
private fun Stat(value: String, label: String) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text(label, style = MaterialTheme.typography.labelMedium)
}
