package com.example

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import androidx.lifecycle.viewModelScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.*
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.*

// --- Data Classes ---

data class Currency(
    val code: String,
    val name: String,
    val symbol: String,
    val flag: String
)

data class ConversionHistory(
    val id: Long,
    val sourceCode: String,
    val sourceAmount: Double,
    val targetCode: String,
    val targetAmount: Double,
    val rate: Double,
    val timestamp: Long
)

// --- ViewModel ---

class ConversionViewModel(private val sharedPrefs: SharedPreferences) : ViewModel() {

    companion object {
        private const val PREF_RATE_USD = "rate_usd"
        private const val PREF_RATE_CNY = "rate_cny"
        private const val PREF_RATE_CDF = "rate_cdf"
        private const val PREF_HISTORY = "conversion_history"

        val AVAILABLE_CURRENCIES = listOf(
            Currency("EUR", "Euro", "€", "🇪🇺"),
            Currency("USD", "Dollar US", "$", "🇺🇸"),
            Currency("CNY", "Yuan Chinois", "¥", "🇨🇳"),
            Currency("CDF", "Franc Congolais", "FC", "🇨🇩")
        )

        // Defaults relative to EUR as base
        const val DEFAULT_USD_RATE = 1.138355
        const val DEFAULT_CNY_RATE = 7.730396
        const val DEFAULT_CDF_RATE = 3081.40
    }

    var sourceAmountString by mutableStateOf("")
        private set

    var sourceCurrency by mutableStateOf(AVAILABLE_CURRENCIES[2]) // CNY
        private set

    var targetCurrency by mutableStateOf(AVAILABLE_CURRENCIES[1]) // USD
        private set

    var rateUsd by mutableStateOf(DEFAULT_USD_RATE)
        private set

    var rateCny by mutableStateOf(DEFAULT_CNY_RATE)
        private set

    var rateCdf by mutableStateOf(DEFAULT_CDF_RATE)
        private set

    var historyList = mutableStateListOf<ConversionHistory>()
        private set

    var isFetchingRates by mutableStateOf(false)
        private set

    var rateFetchStatus by mutableStateOf<String?>(null)
        private set

    init {
        // One-time migration to real exchange rates including CDF
        val ratesUpdated = sharedPrefs.getBoolean("rates_updated_real_2026_cdf_v2", false)
        if (!ratesUpdated) {
            sharedPrefs.edit()
                .putFloat(PREF_RATE_USD, DEFAULT_USD_RATE.toFloat())
                .putFloat(PREF_RATE_CNY, DEFAULT_CNY_RATE.toFloat())
                .putFloat(PREF_RATE_CDF, DEFAULT_CDF_RATE.toFloat())
                .putBoolean("rates_updated_real_2026_cdf_v2", true)
                .apply()
        }

        // Load saved rates
        rateUsd = sharedPrefs.getFloat(PREF_RATE_USD, DEFAULT_USD_RATE.toFloat()).toDouble()
        rateCny = sharedPrefs.getFloat(PREF_RATE_CNY, DEFAULT_CNY_RATE.toFloat()).toDouble()
        rateCdf = sharedPrefs.getFloat(PREF_RATE_CDF, DEFAULT_CDF_RATE.toFloat()).toDouble()

        // Load history
        val savedHistory = sharedPrefs.getString(PREF_HISTORY, "") ?: ""
        loadHistoryFromString(savedHistory)

        // Automatically fetch latest rates on startup
        fetchLatestRates()
    }

    fun fetchLatestRates() {
        viewModelScope.launch(Dispatchers.IO) {
            isFetchingRates = true
            rateFetchStatus = "Mise à jour des taux..."
            
            val primaryUrl = "https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/eur.json"
            val fallbackUrl = "https://latest.currency-api.pages.dev/v1/currencies/eur.json"
            
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()

            var success = tryFetch(client, primaryUrl)
            if (!success) {
                // Try fallback
                success = tryFetch(client, fallbackUrl)
            }

            isFetchingRates = false
            rateFetchStatus = if (success) {
                "Taux de change mis à jour avec succès !"
            } else {
                "Impossible de connecter au CDN. Utilisation des taux locaux."
            }
        }
    }

    private suspend fun tryFetch(client: OkHttpClient, url: String): Boolean {
        val request = Request.Builder().url(url).build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: return false
                    val jsonObject = org.json.JSONObject(body)
                    val eurRates = jsonObject.getJSONObject("eur")
                    val usd = eurRates.getDouble("usd")
                    val cny = eurRates.getDouble("cny")
                    val cdf = if (eurRates.has("cdf")) eurRates.getDouble("cdf") else DEFAULT_CDF_RATE
                    
                    withContext(Dispatchers.Main) {
                        updateUsdRate(usd)
                        updateCnyRate(cny)
                        updateCdfRate(cdf)
                    }
                    return true
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    val ratesMap: Map<String, Double>
        get() = mapOf(
            "EUR" to 1.0,
            "USD" to rateUsd,
            "CNY" to rateCny,
            "CDF" to rateCdf
        )

    val targetAmount: Double
        get() {
            val amount = sourceAmountString.toDoubleOrNull() ?: 0.0
            if (sourceCurrency.code == targetCurrency.code) return amount
            val baseRateSource = ratesMap[sourceCurrency.code] ?: 1.0
            val baseRateTarget = ratesMap[targetCurrency.code] ?: 1.0
            
            // Amount in EUR (base)
            val amountInEur = amount / baseRateSource
            // Converted to target currency
            return amountInEur * baseRateTarget
        }

    val activeExchangeRateText: String
        get() {
            val baseRateSource = ratesMap[sourceCurrency.code] ?: 1.0
            val baseRateTarget = ratesMap[targetCurrency.code] ?: 1.0
            val singleUnitTarget = (1.0 / baseRateSource) * baseRateTarget
            val format = DecimalFormat("#.####")
            return "1 ${sourceCurrency.code} = ${format.format(singleUnitTarget)} ${targetCurrency.code}"
        }

    fun onKeyPress(key: String) {
        if (sourceAmountString == "0" || sourceAmountString == "") {
            if (key != ".") {
                sourceAmountString = key
            } else {
                sourceAmountString = "0."
            }
        } else {
            if (key == ".") {
                if (!sourceAmountString.contains(".")) {
                    sourceAmountString += "."
                }
            } else {
                // Limit input to 8 digits before decimal and 2 digits after decimal
                val parts = sourceAmountString.split(".")
                if (parts.size == 1 && parts[0].length >= 8) return
                if (parts.size == 2 && parts[1].length >= 2) return
                
                sourceAmountString += key
            }
        }
    }

    fun onBackspace() {
        if (sourceAmountString.isNotEmpty()) {
            sourceAmountString = sourceAmountString.dropLast(1)
        }
    }

    fun onClear() {
        sourceAmountString = ""
    }

    fun updateSourceAmountString(newAmount: String) {
        if (newAmount.isEmpty()) {
            sourceAmountString = ""
            return
        }

        // Replace commas with dots
        val normalized = newAmount.replace(",", ".")

        // Keep only digits and decimal point
        val filtered = normalized.filter { it.isDigit() || it == '.' }

        // Ensure at most one dot
        val firstDotIndex = filtered.indexOf('.')
        val sanitized = if (firstDotIndex != -1) {
            val beforeDot = filtered.substring(0, firstDotIndex)
            val afterDot = filtered.substring(firstDotIndex + 1).replace(".", "")
            "$beforeDot.$afterDot"
        } else {
            filtered
        }

        val parts = sanitized.split(".")
        if (parts.size == 1 && parts[0].length > 8) {
            sourceAmountString = parts[0].take(8)
            return
        }
        if (parts.size == 2) {
            val before = parts[0].take(8)
            val after = parts[1].take(2)
            sourceAmountString = "$before.$after"
            return
        }

        sourceAmountString = sanitized
    }

    fun swapCurrencies() {
        val temp = sourceCurrency
        sourceCurrency = targetCurrency
        targetCurrency = temp
    }

    fun selectSourceCurrency(currency: Currency) {
        if (currency == targetCurrency) {
            swapCurrencies()
        } else {
            sourceCurrency = currency
        }
    }

    fun selectTargetCurrency(currency: Currency) {
        if (currency == sourceCurrency) {
            swapCurrencies()
        } else {
            targetCurrency = currency
        }
    }

    fun updateUsdRate(newRate: Double) {
        rateUsd = newRate
        sharedPrefs.edit().putFloat(PREF_RATE_USD, newRate.toFloat()).apply()
    }

    fun updateCnyRate(newRate: Double) {
        rateCny = newRate
        sharedPrefs.edit().putFloat(PREF_RATE_CNY, newRate.toFloat()).apply()
    }

    fun updateCdfRate(newRate: Double) {
        rateCdf = newRate
        sharedPrefs.edit().putFloat(PREF_RATE_CDF, newRate.toFloat()).apply()
    }

    fun restoreDefaultRates() {
        updateUsdRate(DEFAULT_USD_RATE)
        updateCnyRate(DEFAULT_CNY_RATE)
        updateCdfRate(DEFAULT_CDF_RATE)
    }

    fun saveCurrentToHistory() {
        val amount = sourceAmountString.toDoubleOrNull() ?: 0.0
        if (amount <= 0.0) return

        val baseRateSource = ratesMap[sourceCurrency.code] ?: 1.0
        val baseRateTarget = ratesMap[targetCurrency.code] ?: 1.0
        val relativeRate = baseRateTarget / baseRateSource

        val item = ConversionHistory(
            id = System.currentTimeMillis(),
            sourceCode = sourceCurrency.code,
            sourceAmount = amount,
            targetCode = targetCurrency.code,
            targetAmount = targetAmount,
            rate = relativeRate,
            timestamp = System.currentTimeMillis()
        )
        historyList.add(0, item) // Add to top of list
        saveHistoryToPrefs()
    }

    fun deleteHistoryItem(item: ConversionHistory) {
        historyList.remove(item)
        saveHistoryToPrefs()
    }

    fun clearHistory() {
        historyList.clear()
        saveHistoryToPrefs()
    }

    fun loadFromHistory(item: ConversionHistory) {
        val srcCurr = AVAILABLE_CURRENCIES.find { it.code == item.sourceCode } ?: AVAILABLE_CURRENCIES[0]
        val tgtCurr = AVAILABLE_CURRENCIES.find { it.code == item.targetCode } ?: AVAILABLE_CURRENCIES[1]
        
        sourceCurrency = srcCurr
        targetCurrency = tgtCurr
        
        // Format nicely
        val format = DecimalFormat("#.##")
        sourceAmountString = format.format(item.sourceAmount).replace(",", ".")
    }

    private fun saveHistoryToPrefs() {
        val serialized = historyList.joinToString(";") { item ->
            "${item.id},${item.sourceCode},${item.sourceAmount},${item.targetCode},${item.targetAmount},${item.rate},${item.timestamp}"
        }
        sharedPrefs.edit().putString(PREF_HISTORY, serialized).apply()
    }

    private fun loadHistoryFromString(serialized: String) {
        historyList.clear()
        if (serialized.isEmpty()) return
        try {
            val items = serialized.split(";").mapNotNull { line ->
                val parts = line.split(",")
                if (parts.size >= 7) {
                    ConversionHistory(
                        id = parts[0].toLong(),
                        sourceCode = parts[1],
                        sourceAmount = parts[2].toDouble(),
                        targetCode = parts[3],
                        targetAmount = parts[4].toDouble(),
                        rate = parts[5].toDouble(),
                        timestamp = parts[6].toLong()
                    )
                } else null
            }
            historyList.addAll(items)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

class ConversionViewModelFactory(private val sharedPrefs: SharedPreferences) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ConversionViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return ConversionViewModel(sharedPrefs) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

// --- MainActivity Entrypoint ---

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val sharedPrefs = getSharedPreferences("currency_converter_prefs", Context.MODE_PRIVATE)
        setContent {
            MyApplicationTheme {
                val viewModel: ConversionViewModel = viewModel(
                    factory = ConversionViewModelFactory(sharedPrefs)
                )
                ConverterApp(viewModel = viewModel)
            }
        }
    }
}

// --- Composable Layout Components ---

@Composable
fun ConverterApp(viewModel: ConversionViewModel) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        // Gradient Atmospheric Background (Mint style)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(MintBgStart, MintBgEnd)
                    )
                )
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                modifier = Modifier.fillMaxSize()
            ) { innerPadding ->
                ConverterContent(
                    viewModel = viewModel,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }
}

@Composable
fun ConverterContent(viewModel: ConversionViewModel, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // Scrollable Top Column for Header, Cards, Sliders and History
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Elegant Display Header
                item {
                    HeaderSection()
                }

                // Interactive Conversion Area Cards
                item {
                    ConversionCardsContainer(viewModel = viewModel)
                }

                // Active Rate Pill Indicator
                item {
                    ActiveRateIndicator(
                        rateText = viewModel.activeExchangeRateText,
                        isFetching = viewModel.isFetchingRates,
                        statusText = viewModel.rateFetchStatus,
                        onRefresh = { viewModel.fetchLatestRates() }
                    )
                }

                // Rates Adjuster
                item {
                    RatesAdjusterSection(viewModel = viewModel)
                }

                // History List
                if (viewModel.historyList.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Historique",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = DarkGreenText
                            )
                            TextButton(
                                onClick = { viewModel.clearHistory() },
                                colors = ButtonDefaults.textButtonColors(contentColor = ErrorRed)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Effacer l'historique",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Tout effacer", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    items(
                        items = viewModel.historyList,
                        key = { it.id }
                    ) { historyItem ->
                        HistoryItemCard(
                            item = historyItem,
                            onDelete = { viewModel.deleteHistoryItem(historyItem) },
                            onTap = { viewModel.loadFromHistory(historyItem) }
                        )
                    }
                } else {
                    item {
                        EmptyHistoryState()
                    }
                }
            }
        }

        // Fixed Custom FinTech Numeric Keypad
        CustomFintechKeypad(
            onKeyPress = { viewModel.onKeyPress(it) },
            onBackspace = { viewModel.onBackspace() },
            onClear = { viewModel.onClear() },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp, top = 8.dp)
        )
    }
}

@Composable
fun HeaderSection() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Main Title with modern typography & clean look
        Text(
            text = "Moneta",
            style = MaterialTheme.typography.headlineLarge.copy(
                letterSpacing = (-0.5).sp
            ),
            fontWeight = FontWeight.Black,
            color = DarkGreenText,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Clean currency chips/subtext instead of plain bullet characters
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val pillModifier = Modifier
                .background(
                    color = Color.White.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(8.dp)
                )
                .border(
                    width = 0.5.dp,
                    color = Color(0x10285430),
                    shape = RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 8.dp, vertical = 2.dp)

            Row(modifier = pillModifier, verticalAlignment = Alignment.CenterVertically) {
                Text("CNY 🇨🇳", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MutedGreenText)
            }
            Text("•", color = MutedGreenText.copy(alpha = 0.5f))
            Row(modifier = pillModifier, verticalAlignment = Alignment.CenterVertically) {
                Text("USD 🇺🇸", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MutedGreenText)
            }
            Text("•", color = MutedGreenText.copy(alpha = 0.5f))
            Row(modifier = pillModifier, verticalAlignment = Alignment.CenterVertically) {
                Text("EUR 🇪🇺", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MutedGreenText)
            }
            Text("•", color = MutedGreenText.copy(alpha = 0.5f))
            Row(modifier = pillModifier, verticalAlignment = Alignment.CenterVertically) {
                Text("CDF 🇨🇩", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MutedGreenText)
            }
        }
    }
}

@Composable
fun ConversionCardsContainer(viewModel: ConversionViewModel) {
    var isSwappingRotated by remember { mutableStateOf(false) }
    val rotationAngle by animateFloatAsState(
        targetValue = if (isSwappingRotated) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.6f),
        label = "rotation"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // "Client donne" (Source amount card)
            CurrencyCard(
                title = "Vous payez",
                amount = viewModel.sourceAmountString,
                selectedCurrency = viewModel.sourceCurrency,
                onCurrencySelected = { viewModel.selectSourceCurrency(it) },
                backgroundColor = ForestGreen,
                textColor = Color.White,
                isInteractive = true,
                onAmountChanged = { viewModel.updateSourceAmountString(it) },
                modifier = Modifier.testTag("source_card")
            )

            // "Vous recevez" (Target amount card)
            val df = if (viewModel.targetCurrency.code == "CDF") {
                DecimalFormat("#,##0")
            } else {
                DecimalFormat("#,##0.00")
            }
            val targetAmountFormatted = df.format(viewModel.targetAmount)
            CurrencyCard(
                title = "Vous recevez",
                amount = targetAmountFormatted,
                selectedCurrency = viewModel.targetCurrency,
                onCurrencySelected = { viewModel.selectTargetCurrency(it) },
                backgroundColor = WhiteCardBg,
                textColor = DarkGreenText,
                isInteractive = false,
                modifier = Modifier.testTag("target_card")
            )
        }

        // Swap Icon Button in the middle overlap
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.White)
                .border(1.5.dp, ForestGreen, CircleShape)
                .clickable {
                    isSwappingRotated = !isSwappingRotated
                    viewModel.swapCurrencies()
                }
                .shadow(elevation = 2.dp, shape = CircleShape)
                .testTag("swap_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.SwapVert,
                contentDescription = "Inverser les devises",
                tint = ForestGreen,
                modifier = Modifier
                    .size(24.dp)
                    .rotate(rotationAngle)
            )
        }
    }
}

@Composable
fun CurrencyCard(
    title: String,
    amount: String,
    selectedCurrency: Currency,
    onCurrencySelected: (Currency) -> Unit,
    backgroundColor: Color,
    textColor: Color,
    isInteractive: Boolean,
    onAmountChanged: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var expandedMenu by remember { mutableStateOf(false) }

    val cardBorderModifier = if (backgroundColor == WhiteCardBg) {
        Modifier.border(1.dp, Color(0xFFE2EBE4), RoundedCornerShape(24.dp))
    } else {
        Modifier
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(cardBorderModifier)
            .shadow(elevation = 1.5.dp, shape = RoundedCornerShape(24.dp)),
        colors = CardDefaults.cardColors(containerColor = backgroundColor),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Title Pill
                Surface(
                    color = textColor.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Currency Dropdown Selector
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(textColor.copy(alpha = 0.08f))
                            .clickable { expandedMenu = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = selectedCurrency.flag,
                            fontSize = 20.sp
                        )
                        Text(
                            text = selectedCurrency.code,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Black,
                            color = textColor
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Changer",
                            tint = textColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = expandedMenu,
                        onDismissRequest = { expandedMenu = false },
                        modifier = Modifier
                            .background(WhiteCardBg)
                            .width(160.dp)
                    ) {
                        ConversionViewModel.AVAILABLE_CURRENCIES.forEach { currency ->
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(currency.flag, fontSize = 20.sp)
                                        Text(
                                            currency.code,
                                            fontWeight = FontWeight.Bold,
                                            color = DarkGreenText
                                        )
                                        Text(
                                            currency.symbol,
                                            color = MutedGreenText,
                                            fontSize = 12.sp
                                        )
                                    }
                                },
                                onClick = {
                                    onCurrencySelected(currency)
                                    expandedMenu = false
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Large Amount Value
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = selectedCurrency.symbol,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = textColor.copy(alpha = 0.7f)
                )
                
                if (isInteractive) {
                    val keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        BasicTextField(
                            value = amount,
                            onValueChange = onAmountChanged,
                            textStyle = MaterialTheme.typography.displayMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = textColor,
                                textAlign = TextAlign.End
                            ),
                            keyboardOptions = keyboardOptions,
                            singleLine = true,
                            cursorBrush = SolidColor(textColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("source_amount_input")
                        )
                        if (amount.isEmpty()) {
                            Text(
                                text = "0",
                                style = MaterialTheme.typography.displayMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = textColor.copy(alpha = 0.35f),
                                textAlign = TextAlign.End,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                } else {
                    Text(
                        text = amount,
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun ActiveRateIndicator(
    rateText: String,
    isFetching: Boolean,
    statusText: String?,
    onRefresh: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, shape = RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Info taux",
                        tint = ForestGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Taux actuel : $rateText",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = ForestGreen
                    )
                }

                // Refresh button / indicator
                if (isFetching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = ForestGreen,
                        strokeWidth = 2.dp
                    )
                } else {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.size(32.dp).testTag("refresh_rates_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = "Actualiser les taux",
                            tint = ForestGreen,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            statusText?.let { status ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedGreenText,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun SaveToHistoryButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .shadow(2.dp, RoundedCornerShape(16.dp))
            .testTag("save_history_button")
    ) {
        Icon(
            imageVector = Icons.Rounded.BookmarkAdd,
            contentDescription = "Enregistrer la conversion"
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "Enregistrer la conversion",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )
    }
}

@Composable
fun RatesAdjusterSection(viewModel: ConversionViewModel) {
    var isExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(2.dp, RoundedCornerShape(20.dp)),
        colors = CardDefaults.cardColors(containerColor = WhiteCardBg.copy(alpha = 0.9f)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            // Expandable Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isExpanded = !isExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Taux",
                        tint = DarkGreenText,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Ajuster les taux de change",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = DarkGreenText
                    )
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Déplier",
                    tint = DarkGreenText
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val usdFormat = DecimalFormat("0.000")
                    val cnyFormat = DecimalFormat("0.000")
                    val cdfFormat = DecimalFormat("0.0")

                    // Rate USD
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "1 EUR 🇪🇺 = ${usdFormat.format(viewModel.rateUsd)} USD 🇺🇸",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = DarkGreenText
                            )
                        }
                        Slider(
                            value = viewModel.rateUsd.toFloat(),
                            onValueChange = { viewModel.updateUsdRate(it.toDouble()) },
                            valueRange = 0.8f..1.3f,
                            colors = SliderDefaults.colors(
                                thumbColor = ForestGreen,
                                activeTrackColor = ForestGreen,
                                inactiveTrackColor = MintBgEnd
                            )
                        )
                    }

                    // Rate CNY
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "1 EUR 🇪🇺 = ${cnyFormat.format(viewModel.rateCny)} CNY 🇨🇳",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = DarkGreenText
                            )
                        }
                        Slider(
                            value = viewModel.rateCny.toFloat(),
                            onValueChange = { viewModel.updateCnyRate(it.toDouble()) },
                            valueRange = 6.5f..9.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = ForestGreen,
                                activeTrackColor = ForestGreen,
                                inactiveTrackColor = MintBgEnd
                            )
                        )
                    }

                    // Rate CDF
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "1 EUR 🇪🇺 = ${cdfFormat.format(viewModel.rateCdf)} CDF 🇨🇩",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = DarkGreenText
                            )
                        }
                        Slider(
                            value = viewModel.rateCdf.toFloat(),
                            onValueChange = { viewModel.updateCdfRate(it.toDouble()) },
                            valueRange = 2200f..3800f,
                            colors = SliderDefaults.colors(
                                thumbColor = ForestGreen,
                                activeTrackColor = ForestGreen,
                                inactiveTrackColor = MintBgEnd
                            )
                        )
                    }

                    // Reset Button
                    Button(
                        onClick = { viewModel.restoreDefaultRates() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = ForestGreenLight),
                        modifier = Modifier
                            .align(Alignment.End)
                            .border(1.dp, ForestGreenLight, RoundedCornerShape(12.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Réinitialiser",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Valeurs par défaut", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryItemCard(
    item: ConversionHistory,
    onDelete: () -> Unit,
    onTap: () -> Unit
) {
    val srcFlag = ConversionViewModel.AVAILABLE_CURRENCIES.find { it.code == item.sourceCode }?.flag ?: ""
    val tgtFlag = ConversionViewModel.AVAILABLE_CURRENCIES.find { it.code == item.targetCode }?.flag ?: ""

    val srcFormat = if (item.sourceCode == "CDF") DecimalFormat("#,##0") else DecimalFormat("#,##0.00")
    val tgtFormat = if (item.targetCode == "CDF") DecimalFormat("#,##0") else DecimalFormat("#,##0.00")
    val df = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())
    val dateStr = df.format(Date(item.timestamp))

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTap() }
            .shadow(1.dp, RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = WhiteCardBg),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("$srcFlag ${srcFormat.format(item.sourceAmount)} ${item.sourceCode}", fontWeight = FontWeight.Bold, color = DarkGreenText, fontSize = 15.sp)
                    Icon(
                        imageVector = Icons.Default.ArrowForward,
                        contentDescription = "Converti en",
                        tint = MutedGreenText,
                        modifier = Modifier.size(14.dp)
                    )
                    Text("$tgtFlag ${tgtFormat.format(item.targetAmount)} ${item.targetCode}", fontWeight = FontWeight.Black, color = ForestGreen, fontSize = 16.sp)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "$dateStr • Taux: 1 ${item.sourceCode} = ${DecimalFormat("#.####").format(item.rate)} ${item.targetCode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedGreenText
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Supprimer",
                    tint = ErrorRed.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun EmptyHistoryState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.History,
            contentDescription = "Historique vide",
            tint = MutedGreenText.copy(alpha = 0.4f),
            modifier = Modifier.size(36.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Aucune conversion enregistrée",
            style = MaterialTheme.typography.bodyMedium,
            color = MutedGreenText.copy(alpha = 0.7f),
            textAlign = TextAlign.Center
        )
    }
}

// --- Custom FinTech Numeric Keypad ---

@Composable
fun CustomFintechKeypad(
    onKeyPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Row 1: Editing Toolbar (C and ⌫) - perfectly split 50/50
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeypadButton(
                key = "C",
                onClick = onClear,
                onLongClick = onClear,
                modifier = Modifier.weight(1f)
            )
            KeypadButton(
                key = "⌫",
                onClick = onBackspace,
                onLongClick = onClear,
                modifier = Modifier.weight(1f)
            )
        }

        // Row 2: 1, 2, 3
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("1", "2", "3").forEach { digit ->
                KeypadButton(
                    key = digit,
                    onClick = { onKeyPress(digit) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 3: 4, 5, 6
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("4", "5", "6").forEach { digit ->
                KeypadButton(
                    key = digit,
                    onClick = { onKeyPress(digit) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 4: 7, 8, 9
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("7", "8", "9").forEach { digit ->
                KeypadButton(
                    key = digit,
                    onClick = { onKeyPress(digit) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 5: 0 (double-width) and . (single-width)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeypadButton(
                key = "0",
                onClick = { onKeyPress("0") },
                modifier = Modifier.weight(2f)
            )
            KeypadButton(
                key = ".",
                onClick = { onKeyPress(".") },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeypadButton(
    key: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isBackspace = key == "⌫"
    val isClear = key == "C"
    val isDot = key == "."
    
    val buttonBg = when {
        isClear -> Color(0xFFFFF0F1) // Soft premium modern pastel red
        isBackspace -> Color.White.copy(alpha = 0.65f)
        isDot -> Color.White.copy(alpha = 0.65f)
        else -> Color.White.copy(alpha = 0.92f)
    }

    val buttonContentColor = when {
        isClear -> ErrorRed
        isBackspace -> DarkGreenText.copy(alpha = 0.8f)
        else -> DarkGreenText
    }

    val borderColor = when {
        isClear -> ErrorRed.copy(alpha = 0.18f)
        isBackspace -> DarkGreenText.copy(alpha = 0.1f)
        isDot -> DarkGreenText.copy(alpha = 0.1f)
        else -> Color(0x0B285430)
    }

    Card(
        modifier = modifier
            .height(52.dp)
            .border(0.5.dp, borderColor, RoundedCornerShape(16.dp)),
        colors = CardDefaults.cardColors(containerColor = buttonBg),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (isBackspace || isClear) onLongClick else null
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isBackspace) {
                Icon(
                    imageVector = Icons.Rounded.Backspace,
                    contentDescription = "Retour",
                    tint = buttonContentColor,
                    modifier = Modifier.size(20.dp)
                )
            } else if (isClear) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = "Effacer tout",
                        tint = buttonContentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "EFFACER",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        color = buttonContentColor
                    )
                }
            } else {
                Text(
                    text = key,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = buttonContentColor,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
