package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Url
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

// ==========================================
// Network Data Models (Open-Meteo & Gemini)
// ==========================================

@JsonClass(generateAdapter = true)
data class OpenMeteoResponse(
    @Json(name = "current") val current: CurrentWeather?,
    @Json(name = "hourly") val hourly: HourlyForecast?,
    @Json(name = "daily") val daily: DailyForecast?
)

@JsonClass(generateAdapter = true)
data class CurrentWeather(
    @Json(name = "time") val time: String,
    @Json(name = "temperature_2m") val temperature2m: Double,
    @Json(name = "relative_humidity_2m") val relativeHumidity2m: Double,
    @Json(name = "apparent_temperature") val apparentTemperature: Double,
    @Json(name = "is_day") val isDay: Int,
    @Json(name = "precipitation") val precipitation: Double,
    @Json(name = "weather_code") val weatherCode: Int,
    @Json(name = "wind_speed_10m") val windSpeed10m: Double
)

@JsonClass(generateAdapter = true)
data class HourlyForecast(
    @Json(name = "time") val time: List<String>,
    @Json(name = "temperature_2m") val temperature2m: List<Double>,
    @Json(name = "weather_code") val weatherCode: List<Int>
)

@JsonClass(generateAdapter = true)
data class DailyForecast(
    @Json(name = "time") val time: List<String>,
    @Json(name = "weather_code") val weatherCode: List<Int>,
    @Json(name = "temperature_2m_max") val temperature2mMax: List<Double>,
    @Json(name = "temperature_2m_min") val temperature2mMin: List<Double>,
    @Json(name = "precipitation_probability_max") val precipitationProbabilityMax: List<Int>
)

@JsonClass(generateAdapter = true)
data class GeminiRequest(
    @Json(name = "contents") val contents: List<Content>,
    @Json(name = "systemInstruction") val systemInstruction: Content? = null
)

@JsonClass(generateAdapter = true)
data class Content(
    @Json(name = "parts") val parts: List<Part>
)

@JsonClass(generateAdapter = true)
data class Part(
    @Json(name = "text") val text: String
)

@JsonClass(generateAdapter = true)
data class GeminiResponse(
    @Json(name = "candidates") val candidates: List<Candidate>?
)

@JsonClass(generateAdapter = true)
data class Candidate(
    @Json(name = "content") val content: Content?
)

// ==========================================
// Retrofit API Interfaces
// ==========================================

interface WeatherApiService {
    @GET("v1/forecast")
    suspend fun getWeather(
        @Query("latitude") latitude: Double = 34.3142,
        @Query("longitude") longitude: Double = 47.0650,
        @Query("current") current: String = "temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,wind_speed_10m",
        @Query("hourly") hourly: String = "temperature_2m,weather_code",
        @Query("daily") daily: String = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max",
        @Query("timezone") timezone: String = "Asia/Tehran"
    ): OpenMeteoResponse
}

interface GeminiApiService {
    @POST
    suspend fun generateContent(
        @Url url: String,
        @Body request: GeminiRequest
    ): GeminiResponse
}

// ==========================================
// States & Enums
// ==========================================

sealed interface WeatherUiState {
    object Loading : WeatherUiState
    data class Success(val weather: OpenMeteoResponse) : WeatherUiState
    data class Error(val message: String) : WeatherUiState
}

sealed interface AiUiState {
    object Idle : AiUiState
    object Loading : AiUiState
    data class Success(val advice: String, val isOffline: Boolean = false) : AiUiState
    data class Error(val message: String) : AiUiState
}

// ==========================================
// Weather Code Decoder Helpers
// ==========================================

object WeatherDecoder {
    fun getDescription(code: Int): String {
        return when (code) {
            0 -> "آفتابی و صاف"
            1, 2, 3 -> "عمدتاً آفتابی و نیمه ابری"
            45, 48 -> "مه‌ آلود"
            51, 53, 55 -> "باران نم‌نم و ملایم"
            56, 57 -> "باران ریزه یخ‌بندان"
            61, 63, 65 -> "بارش باران مداوم"
            66, 67 -> "باران یخ‌بندان مداوم"
            71, 73, 75 -> "بارش برف زمستانی"
            77 -> "دانه‌های ریز برف"
            80, 81, 82 -> "رگبار باران شدید"
            85, 86 -> "رگبار برف پراکنده"
            95 -> "طوفان و رعد و برق"
            96, 99 -> "رعد و برق همراه با تگرگ"
            else -> "شرایط جوی متغیر"
        }
    }

    fun getEmoji(code: Int): String {
        return when (code) {
            0 -> "☀️"
            1, 2, 3 -> "⛅"
            45, 48 -> "🌫️"
            51, 53, 55 -> "💧"
            56, 57 -> "🥶"
            61, 63, 65 -> "🌧️"
            66, 67 -> "🌨️"
            71, 73, 75 -> "❄️"
            77 -> "🌨️"
            80, 81, 82 -> "🌦️"
            85, 86 -> "☃️"
            95 -> "⚡"
            96, 99 -> "⛈️"
            else -> "🌤️"
        }
    }
}

// ==========================================
// ViewModel for State Management
// ==========================================

class WeatherViewModel : ViewModel() {
    private val _weatherState = MutableStateFlow<WeatherUiState>(WeatherUiState.Loading)
    val weatherState: StateFlow<WeatherUiState> = _weatherState.asStateFlow()

    private val _aiState = MutableStateFlow<AiUiState>(AiUiState.Idle)
    val aiState: StateFlow<AiUiState> = _aiState.asStateFlow()

    private val _isCelsius = MutableStateFlow(true)
    val isCelsius: StateFlow<Boolean> = _isCelsius.asStateFlow()

    private val _currentCityName = MutableStateFlow("کرمانشاه")
    val currentCityName: StateFlow<String> = _currentCityName.asStateFlow()

    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val weatherRetrofit = Retrofit.Builder()
        .baseUrl("https://api.open-meteo.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    private val geminiRetrofit = Retrofit.Builder()
        .baseUrl("https://generativelanguage.googleapis.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    private val weatherService = weatherRetrofit.create(WeatherApiService::class.java)
    private val geminiService = geminiRetrofit.create(GeminiApiService::class.java)

    init {
        fetchWeather()
    }

    fun toggleTemperatureUnit() {
        _isCelsius.value = !_isCelsius.value
    }

    fun fetchWeather(latitude: Double = 34.3142, longitude: Double = 47.0650, cityName: String = "کرمانشاه") {
        _currentCityName.value = cityName
        viewModelScope.launch(Dispatchers.IO) {
            _weatherState.value = WeatherUiState.Loading
            try {
                val response = weatherService.getWeather(
                    latitude = latitude,
                    longitude = longitude,
                    timezone = "Asia/Tehran"
                )
                _weatherState.value = WeatherUiState.Success(response)
                generateAiAdvice(response, cityName)
            } catch (e: Exception) {
                _weatherState.value = WeatherUiState.Error("خطا در دریافت اطلاعات هواشناسی: ${e.localizedMessage}")
            }
        }
    }

    fun generateAiAdvice(weatherResponse: OpenMeteoResponse, cityName: String = "کرمانشاه") {
        val current = weatherResponse.current ?: return
        val temp = current.temperature2m
        val desc = WeatherDecoder.getDescription(current.weatherCode)
        val humidity = current.relativeHumidity2m
        val wind = current.windSpeed10m

        val apiKey = BuildConfig.GEMINI_API_KEY

        // Check if API key is empty or placeholder
        if (apiKey.isBlank() || apiKey == "MY_GEMINI_API_KEY") {
            generateOfflineAdvice(temp, current.weatherCode, humidity, wind, cityName)
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _aiState.value = AiUiState.Loading
            try {
                val prompt = """
                    شما یک کارشناس دلسوز و باصفای هواشناسی محلی در شهرستان $cityName استان کرمانشاه ایران هستید. 
                    با توجه به اطلاعات واقعی وضعیت جوی فعلی $cityName، یک تحلیل جذاب، دوستانه و صمیمی به زبان فارسی بنویسید.
                    اطلاعات فعلی:
                    - دمای فعلی: $temp درجه سانتی‌گراد
                    - وضعیت آسمان: $desc
                    - رطوبت: $humidity درصد
                    - سرعت باد: $wind کیلومتر بر ساعت

                    لحن شما باید بسیار گرم، صمیمی، پرانرژی و با چاشنی فرهنگ منطقه $cityName و کرمانشاه (مانند اشاره به جاذبه‌های بیستون، طاق‌بستان، اورامانات، یا خوراکی‌هایی مثل نان برنجی، دنده کباب یا کاک) باشد.
                    همچنین توصیه‌های کاربردی و کوتاه متناسب با این آب و هوا به شهروندان محلی ارائه دهید. متن را کوتاه و حداکثر در ۳ یا ۴ جمله‌ی جذاب بنویسید تا در کارت برنامه جا شود.
                """.trimIndent()

                val request = GeminiRequest(
                    contents = listOf(Content(parts = listOf(Part(text = prompt)))),
                    systemInstruction = Content(parts = listOf(Part(text = "شما یک راهنمای صمیمی و باصفای کرمانشاهی هستید که همیشه به زبان فارسی صحبت می‌کند.")))
                )

                val url = "v1beta/models/gemini-3.5-flash:generateContent?key=$apiKey"
                val response = geminiService.generateContent(url, request)
                val adviceText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text

                if (!adviceText.isNullOrBlank()) {
                    _aiState.value = AiUiState.Success(adviceText, isOffline = false)
                } else {
                    generateOfflineAdvice(temp, current.weatherCode, humidity, wind, cityName)
                }
            } catch (e: Exception) {
                generateOfflineAdvice(temp, current.weatherCode, humidity, wind, cityName)
            }
        }
    }

    private fun generateOfflineAdvice(temp: Double, code: Int, humidity: Double, wind: Double, cityName: String) {
        val baseMessage = when {
            code in listOf(51, 53, 55, 61, 63, 65, 80, 81, 82) -> {
                "امروز $cityName بارانی و پربرکت است! 🌧️ چتر خود را همراه داشته باشید. قدم زدن در محوطه بارانی منطقه با بوی دلنشین سنگ‌ها بسیار رویایی است، اما حتماً لباس مناسب بپوشید تا سرما نخورید."
            }
            temp >= 33.0 -> {
                "هوای $cityName امروز تابستانی و نسبتاً گرم است! ☀️ ترجیحاً ساعات میانی روز را در خانه یا سایه بمانید. نوشیدن آب خنک محلی و استراحت در سایه‌سار درختان بسیار پیشنهاد می‌شود."
            }
            temp <= 12.0 -> {
                "هوای خنک و کوهستانی در دیار زیبای $cityName! ❄️ لباس گرم و شیک کُردی یا ژاکت خود را بپوشید. نوشیدن یک فنجان چای داغ زغالی یا خوردن نان کلانه داغ همراه با دوغ محلی بسیار می‌چسبد!"
            }
            else -> {
                "آب و هوای $cityName امروز به شدت مطبوع، دلپذیر و بهاری است! 🌸 بهترین فرصت برای گشت و گذار در تفرجگاه‌های منطقه زیبا و سرسبز است. از این هوای بهشتی نهایت لذت را بریزید!"
            }
        }
        _aiState.value = AiUiState.Success(baseMessage, isOffline = true)
    }
}

// ==========================================
// Main Activity
// ==========================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    KermanshahWeatherApp()
                }
            }
        }
    }
}

// ==========================================
// Jetpack Compose Screens
// ==========================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KermanshahWeatherApp() {
    val viewModel: WeatherViewModel = viewModel()
    val weatherState by viewModel.weatherState.collectAsState()
    val aiState by viewModel.aiState.collectAsState()
    val isCelsius by viewModel.isCelsius.collectAsState()
    val currentCity by viewModel.currentCityName.collectAsState()
    var selectedTab by remember { mutableStateOf(0) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = {
                ImmersiveBottomNavigation(
                    selectedTab = selectedTab,
                    onTabSelected = { selectedTab = it }
                )
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF1A1C1E))
            ) {
                // Ambient Immersive Gradient
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0xFF4A6274).copy(alpha = 0.5f),
                                    Color(0xFF1A1C1E).copy(alpha = 0.9f),
                                    Color(0xFF1A1C1E)
                                )
                            )
                        )
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = paddingValues.calculateBottomPadding())
                ) {
                    when (selectedTab) {
                        0 -> {
                            // Home Weather Screen
                            when (val state = weatherState) {
                                is WeatherUiState.Loading -> {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            CircularProgressIndicator(color = Color(0xFF60A5FA))
                                            Spacer(modifier = Modifier.height(16.dp))
                                            Text(
                                                "در حال دریافت اطلاعات آب و هوای $currentCity...",
                                                fontSize = 15.sp,
                                                color = Color(0xFF94A3B8)
                                            )
                                        }
                                    }
                                }
                                is WeatherUiState.Success -> {
                                    WeatherHomeContent(
                                        cityName = currentCity,
                                        weather = state.weather,
                                        aiState = aiState,
                                        isCelsius = isCelsius,
                                        onRefreshAi = { viewModel.generateAiAdvice(state.weather, currentCity) },
                                        onRefreshAll = { viewModel.fetchWeather(cityName = currentCity) }
                                    )
                                }
                                is WeatherUiState.Error -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Card(
                                            shape = RoundedCornerShape(32.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color.Red.copy(alpha = 0.1f)),
                                            border = BorderStroke(1.dp, Color.Red.copy(alpha = 0.2f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(24.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text("⚠️", fontSize = 48.sp)
                                                Spacer(modifier = Modifier.height(16.dp))
                                                Text(
                                                    "بروز خطا در اتصال",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 18.sp,
                                                    color = Color.White
                                                )
                                                Spacer(modifier = Modifier.height(8.dp))
                                                Text(
                                                    state.message,
                                                    textAlign = TextAlign.Center,
                                                    fontSize = 14.sp,
                                                    color = Color(0xFF94A3B8)
                                                )
                                                Spacer(modifier = Modifier.height(24.dp))
                                                Button(
                                                    onClick = { viewModel.fetchWeather(cityName = currentCity) },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = Color(0xFF60A5FA)
                                                    ),
                                                    shape = RoundedCornerShape(12.dp)
                                                ) {
                                                    Text("تلاش مجدد", color = Color.Black, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            StationMapTab(
                                currentCity = currentCity,
                                onCitySelected = { lat, lon, name ->
                                    viewModel.fetchWeather(latitude = lat, longitude = lon, cityName = name)
                                    selectedTab = 0 // Auto go back to Home
                                }
                            )
                        }
                        2 -> {
                            AlertsTab(
                                currentCity = currentCity,
                                weatherState = weatherState
                            )
                        }
                        3 -> {
                            SettingsTab(
                                isCelsius = isCelsius,
                                onToggleUnit = { viewModel.toggleTemperatureUnit() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WeatherContent(
    weather: OpenMeteoResponse,
    aiState: AiUiState,
    onRefreshAi: () -> Unit
) {
    val viewModel: WeatherViewModel = viewModel()
    val isCelsius by viewModel.isCelsius.collectAsState()
    val currentCity by viewModel.currentCityName.collectAsState()
    
    WeatherHomeContent(
        cityName = currentCity,
        weather = weather,
        aiState = aiState,
        isCelsius = isCelsius,
        onRefreshAi = onRefreshAi,
        onRefreshAll = { viewModel.fetchWeather(cityName = currentCity) }
    )
    return
}

@Composable
fun OriginalWeatherContent(
    weather: OpenMeteoResponse,
    aiState: AiUiState,
    onRefreshAi: () -> Unit
) {
    val current = weather.current ?: return
    val isDayTime = current.isDay == 1

    // Dynamic Atmospheric Gradients based on Day/Night status
    val weatherCardGradient = if (isDayTime) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF29B6F6), // Sky Blue Light
                Color(0xFF0288D1)  // Deep Sky Blue
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF1A237E), // Indigo Dark
                Color(0xFF0D47A1)  // Cosmic Deep Blue
            )
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("weather_scroll_column"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Beautiful Hero Photo Banner of Kermanshah (Taq-e Bostan)
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .clip(RoundedCornerShape(24.dp))
            ) {
                // Generated image asset
                Image(
                    painter = painterResource(id = R.drawable.kermanshah_weather_banner_1782338132214),
                    contentDescription = "طاق بستان کرمانشاه زیبای من",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                // Dark gradient overlay for text readability
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp)
                ) {
                    Text(
                        "کرمانشاه، گهواره تمدن",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                    Text(
                        "آب و هوای زنده و توصیه‌های هوشمند روزانه",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp
                    )
                }
            }
        }

        // 2. Main Live Temperature Card
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("current_weather_card"),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Box(
                    modifier = Modifier
                        .background(weatherCardGradient)
                        .padding(24.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "کرمانشاه زیبا",
                                    color = Color.White,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "هم‌اکنون",
                                    color = Color.White.copy(alpha = 0.7f),
                                    fontSize = 14.sp
                                )
                            }
                            // Huge Weather Status Emoji
                            Text(
                                text = WeatherDecoder.getEmoji(current.weatherCode),
                                fontSize = 54.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(
                                text = "${current.temperature2m.toInt()}°",
                                color = Color.White,
                                fontSize = 72.sp,
                                fontWeight = FontWeight.Light
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.padding(bottom = 14.dp)) {
                                Text(
                                    text = WeatherDecoder.getDescription(current.weatherCode),
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "احساس واقعی: ${current.apparentTemperature.toInt()}°C",
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 13.sp
                                )
                            }
                        }

                        Divider(
                            color = Color.White.copy(alpha = 0.2f),
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )

                        // Weather parameters grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            WeatherDetailItem(
                                emoji = "💧",
                                title = "رطوبت",
                                value = "${current.relativeHumidity2m.toInt()}%"
                            )
                            WeatherDetailItem(
                                emoji = "💨",
                                title = "سرعت باد",
                                value = "${current.windSpeed10m.toInt()} km/h"
                            )
                            WeatherDetailItem(
                                emoji = "🌧️",
                                title = "بارندگی",
                                value = "${current.precipitation} mm"
                            )
                        }
                    }
                }
            }
        }

        // 3. AI Smart Advisor Card
        item {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_analysis_card")
            ) {
                Column(
                    modifier = Modifier.padding(20.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = "هوش مصنوعی",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "تحلیل هوشمند هواشناسی (Gemini)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }

                        // Mini refresh button for AI Advice
                        IconButton(
                            onClick = onRefreshAi,
                            modifier = Modifier.size(28.dp).testTag("reanalyze_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = "تحلیل مجدد",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    AnimatedVisibility(
                        visible = aiState is AiUiState.Loading,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                "هوش مصنوعی در حال تحلیل وضعیت کرمانشاه...",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                            )
                        }
                    }

                    if (aiState is AiUiState.Success) {
                        val data = aiState as AiUiState.Success
                        Column {
                            Text(
                                text = data.advice,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                lineHeight = 22.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = if (data.isOffline) "⚡ موتور تحلیل هوشمند محلی فعال است" else "✨ تحلیل برخط با مدل هوش مصنوعی Gemini",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                            )
                        }
                    }

                    if (aiState is AiUiState.Error) {
                        Text(
                            text = "تحلیل هوشمند موقتاً در دسترس نیست. برای بازنشانی روی دکمه ستاره کلیک کنید.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // 4. Hourly Forecast Section (Next 24 hours)
        item {
            Column {
                Text(
                    text = "پیش‌بینی ساعتی امروز",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                )

                val hourly = weather.hourly
                if (hourly != null) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("hourly_forecast_row"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        // Show next 24 hours
                        val maxHours = minOf(hourly.time.size, 24)
                        items(maxHours) { index ->
                            val rawTime = hourly.time[index]
                            // Extract hour "HH:mm" from "YYYY-MM-DDTHH:mm"
                            val hourStr = try {
                                rawTime.substringAfter("T")
                            } catch (e: Exception) {
                                rawTime
                            }

                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier.width(80.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = hourStr,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = WeatherDecoder.getEmoji(hourly.weatherCode[index]),
                                        fontSize = 24.sp
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "${hourly.temperature2m[index].toInt()}°",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. 7-Day Forecast Section
        item {
            Column {
                Text(
                    text = "پیش‌بینی ۷ روز آینده",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                )

                val daily = weather.daily
                if (daily != null) {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("daily_forecast_list")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val daysCount = daily.time.size
                            for (i in 0 until daysCount) {
                                val dateStr = daily.time[i]
                                val dayName = getPersianDayName(dateStr, i)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Day title
                                    Text(
                                        text = dayName,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                        modifier = Modifier.width(90.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    // Weather symbol & desc
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.width(110.dp)
                                    ) {
                                        Text(
                                            text = WeatherDecoder.getEmoji(daily.weatherCode[i]),
                                            fontSize = 20.sp
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = WeatherDecoder.getDescription(daily.weatherCode[i]),
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                            maxLines = 1
                                        )
                                    }

                                    // Min / Max temperature
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${daily.temperature2mMax[i].toInt()}°",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "${daily.temperature2mMin[i].toInt()}°",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        )
                                    }
                                }

                                if (i < daysCount - 1) {
                                    Divider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WeatherDetailItem(
    emoji: String,
    title: String,
    value: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = emoji,
            fontSize = 28.sp,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp
        )
        Text(
            text = value,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
    }
}

// Simple Persian day mapper helper
fun getPersianDayName(dateStr: String, index: Int): String {
    if (index == 0) return "امروز"
    if (index == 1) return "فردا"

    return try {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val date = format.parse(dateStr)
        val dayOfWeekFormat = SimpleDateFormat("EEEE", Locale("fa", "IR"))
        val rawName = dayOfWeekFormat.format(date ?: Date())
        
        // Translate standard English days to Persian just in case JVM locales fallback
        when (rawName.lowercase()) {
            "saturday", "شنبه" -> "شنبه"
            "sunday", "یکشنبه" -> "یکشنبه"
            "monday", "دوشنبه" -> "دوشنبه"
            "tuesday", "سه‌شنبه" -> "سه‌شنبه"
            "wednesday", "چهارشنبه" -> "چهارشنبه"
            "thursday", "پنجشنبه", "پنج‌شنبه" -> "پنج‌شنبه"
            "friday", "جمعه" -> "جمعه"
            else -> rawName
        }
    } catch (e: Exception) {
        dateStr
    }
}

@Composable
fun WeatherHomeContent(
    cityName: String,
    weather: OpenMeteoResponse,
    aiState: AiUiState,
    isCelsius: Boolean,
    onRefreshAi: () -> Unit,
    onRefreshAll: () -> Unit
) {
    val current = weather.current ?: return
    
    // Find high/low bounds from daily response or set fallback values
    val highTemp = weather.daily?.temperature2mMax?.firstOrNull() ?: 24.0
    val lowTemp = weather.daily?.temperature2mMin?.firstOrNull() ?: 16.0

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            ImmersiveHeader(
                cityName = cityName,
                onSearchClick = {},
                onMenuClick = { onRefreshAll() }
            )
        }

        item {
            MainTemperatureDisplay(
                temp = current.temperature2m,
                isCelsius = isCelsius,
                weatherCode = current.weatherCode,
                highTemp = highTemp,
                lowTemp = lowTemp
            )
        }

        item {
            GlassmorphicMetricsRow(
                humidity = current.relativeHumidity2m,
                windSpeed = current.windSpeed10m,
                precipitation = current.precipitation
            )
        }

        item {
            GlassmorphicHourlyForecast(
                hourly = weather.hourly,
                isCelsius = isCelsius
            )
        }

        item {
            GlassmorphicAiAdvisor(
                aiState = aiState,
                onRefreshAi = onRefreshAi
            )
        }

        item {
            Glassmorphic7DayForecast(
                daily = weather.daily,
                isCelsius = isCelsius
            )
        }
    }
}

@Composable
fun ImmersiveHeader(
    cityName: String,
    onSearchClick: () -> Unit,
    onMenuClick: () -> Unit
) {
    val todayDate = getPersianTodayDate()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // City Name & Date Info
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Text("🔍", fontSize = 18.sp)
            }
            Column {
                Text(
                    text = cityName,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
                Text(
                    text = "امروز، $todayDate",
                    color = Color(0xFF94A3B8), // slate-400
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // More Options or Refresh button
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.1f))
                .testTag("refresh_action_icon"),
            contentAlignment = Alignment.Center
        ) {
            IconButton(onClick = onMenuClick) {
                Text("⋮", color = Color.White, fontSize = 18.sp)
            }
        }
    }
}

@Composable
fun MainTemperatureDisplay(
    temp: Double,
    isCelsius: Boolean,
    weatherCode: Int,
    highTemp: Double,
    lowTemp: Double
) {
    val emoji = WeatherDecoder.getEmoji(weatherCode)
    val desc = WeatherDecoder.getDescription(weatherCode)
    
    val formattedTemp = if (isCelsius) "${temp.toInt()}°" else "${(temp * 1.8 + 32).toInt()}°"
    val formattedHigh = if (isCelsius) "${highTemp.toInt()}°" else "${(highTemp * 1.8 + 32).toInt()}°"
    val formattedLow = if (isCelsius) "${lowTemp.toInt()}°" else "${(lowTemp * 1.8 + 32).toInt()}°"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.wrapContentSize(),
            contentAlignment = Alignment.Center
        ) {
            // Temperature Text
            Text(
                text = formattedTemp,
                fontSize = 100.sp,
                fontWeight = FontWeight.ExtraLight,
                color = Color.White,
                lineHeight = 100.sp
            )
            // Floating Emoji
            Text(
                text = emoji,
                fontSize = 54.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-36).dp, y = (-12).dp)
            )
        }
        
        Text(
            text = desc,
            fontSize = 22.sp,
            fontWeight = FontWeight.Light,
            color = Color(0xFFCBD5E1), // slate-300
            modifier = Modifier.padding(top = 4.dp)
        )
        
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp)
        ) {
            Text(
                text = "بیشینه: $formattedHigh",
                fontSize = 14.sp,
                color = Color(0xFF94A3B8), // slate-400
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "|",
                fontSize = 14.sp,
                color = Color(0xFF94A3B8).copy(alpha = 0.3f),
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "کمینه: $formattedLow",
                fontSize = 14.sp,
                color = Color(0xFF94A3B8), // slate-400
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun GlassmorphicHourlyForecast(
    hourly: HourlyForecast?,
    isCelsius: Boolean
) {
    if (hourly == null) return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(32.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "پیش‌بینی ساعتی",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE2E8F0) // slate-200
                )
                Text(
                    text = "مشاهده همه",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF60A5FA) // blue-400
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val maxHours = minOf(hourly.time.size, 24)
                items(maxHours) { index ->
                    val rawTime = hourly.time[index]
                    val hourStr = try {
                        rawTime.substringAfter("T")
                    } catch (e: Exception) {
                        rawTime
                    }
                    val isNow = index == 0
                    val opacity = if (isNow) 1f else 0.7f
                    val tempValue = hourly.temperature2m[index]
                    val formattedHourTemp = if (isCelsius) "${tempValue.toInt()}°" else "${(tempValue * 1.8 + 32).toInt()}°"

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .width(55.dp)
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isNow) "الان" else hourStr,
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8).copy(alpha = opacity), // slate-400
                            fontWeight = if (isNow) FontWeight.Bold else FontWeight.Normal
                        )
                        Text(
                            text = WeatherDecoder.getEmoji(hourly.weatherCode[index]),
                            fontSize = 20.sp
                        )
                        Text(
                            text = formattedHourTemp,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = opacity)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GlassmorphicMetricsRow(
    humidity: Double,
    windSpeed: Double,
    precipitation: Double
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Humidity Card
        Card(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("💧", fontSize = 14.sp)
                    Text(
                        text = "رطوبت",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF94A3B8) // slate-400
                    )
                }
                Text(
                    text = "${humidity.toInt()}%",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                
                // Beautiful linear progress bar matching Tailwind's bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.1f))
                        .padding(top = 2.dp)
                ) {
                    val widthFraction = (humidity / 100f).toFloat().coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(widthFraction)
                            .background(Color(0xFF60A5FA), RoundedCornerShape(50))
                    )
                }
            }
        }

        // Wind Speed Card
        Card(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("🌬️", fontSize = 14.sp)
                    Text(
                        text = "سرعت باد",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF94A3B8) // slate-400
                    )
                }
                Text(
                    text = "${windSpeed.toInt()} ک/س",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "شمال غربی",
                    fontSize = 10.sp,
                    color = Color(0xFF64748B) // slate-500
                )
            }
        }
    }
}

@Composable
fun GlassmorphicAiAdvisor(
    aiState: AiUiState,
    onRefreshAi: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(32.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("✨", fontSize = 18.sp)
                    Text(
                        text = "تحلیل هوشمند هواشناسی (Gemini)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE2E8F0) // slate-200
                    )
                }
                
                IconButton(
                    onClick = onRefreshAi,
                    modifier = Modifier.size(28.dp).testTag("reanalyze_button")
                ) {
                    Text("⭐", fontSize = 14.sp)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            AnimatedVisibility(
                visible = aiState is AiUiState.Loading,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF60A5FA)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        "هوش مصنوعی در حال تحلیل وضعیت منطقه...",
                        fontSize = 13.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            }

            if (aiState is AiUiState.Success) {
                val data = aiState as AiUiState.Success
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = data.advice,
                        fontSize = 14.sp,
                        color = Color(0xFFCBD5E1), // slate-300
                        lineHeight = 22.sp
                    )
                    Text(
                        text = if (data.isOffline) "⚡ موتور تحلیل هوشمند محلی فعال است" else "✨ تحلیل برخط با مدل هوش مصنوعی Gemini",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF60A5FA)
                    )
                }
            }

            if (aiState is AiUiState.Error) {
                Text(
                    text = "تحلیل هوشمند موقتاً در دسترس نیست. برای بازنشانی روی ستاره کلیک کنید.",
                    fontSize = 13.sp,
                    color = Color(0xFFF87171) // red-400
                )
            }
        }
    }
}

@Composable
fun Glassmorphic7DayForecast(
    daily: DailyForecast?,
    isCelsius: Boolean
) {
    if (daily == null) return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .testTag("daily_forecast_list"),
        shape = RoundedCornerShape(32.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "پیش‌بینی ۷ روز آینده",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFE2E8F0) // slate-200
            )

            val daysCount = daily.time.size
            for (i in 0 until daysCount) {
                val dateStr = daily.time[i]
                val dayName = getPersianDayName(dateStr, i)
                val emoji = WeatherDecoder.getEmoji(daily.weatherCode[i])
                val desc = WeatherDecoder.getDescription(daily.weatherCode[i])
                
                val maxVal = daily.temperature2mMax[i]
                val minVal = daily.temperature2mMin[i]
                val formattedMax = if (isCelsius) "${maxVal.toInt()}°" else "${(maxVal * 1.8 + 32).toInt()}°"
                val formattedMin = if (isCelsius) "${minVal.toInt()}°" else "${(minVal * 1.8 + 32).toInt()}°"

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = dayName,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = Color(0xFFCBD5E1), // slate-300
                        modifier = Modifier.width(80.dp)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.width(120.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(text = emoji, fontSize = 18.sp)
                        Text(
                            text = desc,
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8), // slate-400
                            maxLines = 1
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = formattedMax,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                        Text(
                            text = formattedMin,
                            fontSize = 12.sp,
                            color = Color(0xFF64748B) // slate-500
                        )
                    }
                }

                if (i < daysCount - 1) {
                    Divider(color = Color.White.copy(alpha = 0.05f))
                }
            }
        }
    }
}

@Composable
fun ImmersiveBottomNavigation(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
        color = Color(0xFF1A1C1E).copy(alpha = 0.85f),
        border = BorderStroke(width = 0.5.dp, color = Color.White.copy(alpha = 0.05f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val items = listOf(
                NavigationItem("خانه", "🏠", 0),
                NavigationItem("نقشه", "📍", 1),
                NavigationItem("هشدار", "🔔", 2),
                NavigationItem("تنظیمات", "⚙️", 3)
            )

            for (item in items) {
                val isSelected = selectedTab == item.index
                val contentColor = if (isSelected) Color(0xFF60A5FA) else Color(0xFF64748B)
                
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .testTag("nav_tab_${item.index}")
                        .clickable { onTabSelected(item.index) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xFF60A5FA).copy(alpha = 0.15f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = item.emoji, fontSize = 20.sp)
                        }
                    } else {
                        Text(text = item.emoji, fontSize = 20.sp, modifier = Modifier.padding(bottom = 4.dp))
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = item.title,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = contentColor
                    )
                }
            }
        }
    }
}

data class NavigationItem(val title: String, val emoji: String, val index: Int)

@Composable
fun StationMapTab(
    currentCity: String,
    onCitySelected: (Double, Double, String) -> Unit
) {
    val citiesList = listOf(
        CityInfo("کرمانشاه", 34.3142, 47.0650, "دیار طاق‌بستان و دنده کباب"),
        CityInfo("پاوه", 35.0434, 46.3556, "بهشت اورامانات با بافت پلکانی"),
        CityInfo("سنقر", 34.7837, 47.6002, "شهر دشت‌های سرسبز سنقر و کلیایی"),
        CityInfo("قصر شیرین", 34.5146, 45.5783, "دیار نخلستان‌های گرم و کهن"),
        CityInfo("کنگاور", 34.5027, 47.9647, "خانه معبد باستانی آناهیتا"),
        CityInfo("اسلام‌آباد غرب", 34.1092, 46.5283, "پایتخت تاریخی جنگل‌های بلوط زاگرس")
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(bottom = 8.dp)) {
                Text(
                    text = "نقشه ایستگاه‌های هواشناسی استان",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "یک ایستگاه را جهت دریافت آب و هوای زنده انتخاب کنید",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        // Schematic regional map outline of Kermanshah province stations
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "نقشه شماتیک استان کرمانشاه",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier.padding(bottom = 16.dp)
                    )

                    // Draw abstract regions
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .background(Color.White.copy(alpha = 0.02f), RoundedCornerShape(24.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(24.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "🏔️🏔️🏔️",
                            fontSize = 60.sp,
                            color = Color.White.copy(alpha = 0.03f),
                            modifier = Modifier.align(Alignment.Center)
                        )
                        
                        // Scatter cities inside the box relative to geographic position
                        // پاوه (North West)
                        CityBadgeOnMap(
                            cityName = "پاوه",
                            tempStr = "خنک",
                            isSelected = currentCity == "پاوه",
                            modifier = Modifier.align(Alignment.TopStart).offset(x = 40.dp, y = 30.dp),
                            onClick = { onCitySelected(35.0434, 46.3556, "پاوه") }
                        )

                        // سنقر (North East)
                        CityBadgeOnMap(
                            cityName = "سنقر",
                            tempStr = "معتدل",
                            isSelected = currentCity == "سنقر",
                            modifier = Modifier.align(Alignment.TopEnd).offset(x = (-40).dp, y = 30.dp),
                            onClick = { onCitySelected(34.7837, 47.6002, "سنقر") }
                        )

                        // کرمانشاه (Center)
                        CityBadgeOnMap(
                            cityName = "کرمانشاه",
                            tempStr = "فعال",
                            isSelected = currentCity == "کرمانشاه",
                            modifier = Modifier.align(Alignment.Center),
                            onClick = { onCitySelected(34.3142, 47.0650, "کرمانشاه") }
                        )

                        // کنگاور (East)
                        CityBadgeOnMap(
                            cityName = "کنگاور",
                            tempStr = "تاریخی",
                            isSelected = currentCity == "کنگاور",
                            modifier = Modifier.align(Alignment.CenterEnd).offset(x = (-20).dp, y = 10.dp),
                            onClick = { onCitySelected(34.5027, 47.9647, "کنگاور") }
                        )

                        // قصر شیرین (West)
                        CityBadgeOnMap(
                            cityName = "قصر شیرین",
                            tempStr = "گرمسیری",
                            isSelected = currentCity == "قصر شیرین",
                            modifier = Modifier.align(Alignment.CenterStart).offset(x = 20.dp, y = 10.dp),
                            onClick = { onCitySelected(34.5146, 45.5783, "قصر شیرین") }
                        )

                        // اسلام‌آباد غرب (South West)
                        CityBadgeOnMap(
                            cityName = "اسلام‌آباد غرب",
                            tempStr = "کوهستانی",
                            isSelected = currentCity == "اسلام‌آباد غرب",
                            modifier = Modifier.align(Alignment.BottomStart).offset(x = 50.dp, y = (-30).dp),
                            onClick = { onCitySelected(34.1092, 46.5283, "اسلام‌آباد غرب") }
                        )
                    }
                }
            }
        }

        // List of cities
        items(citiesList.size) { index ->
            val city = citiesList[index]
            val isCurrent = city.name == currentCity

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onCitySelected(city.latitude, city.longitude, city.name) },
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isCurrent) Color(0xFF60A5FA).copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f)
                ),
                border = BorderStroke(
                    1.dp,
                    if (isCurrent) Color(0xFF60A5FA).copy(alpha = 0.5f) else Color.White.copy(alpha = 0.05f)
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = city.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = city.description,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8),
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    
                    Box(
                        modifier = Modifier
                            .background(
                                if (isCurrent) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.1f),
                                RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (isCurrent) "فعال" else "انتخاب ایستگاه",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isCurrent) Color.Black else Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CityBadgeOnMap(
    cityName: String,
    tempStr: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isSelected) Color(0xFF60A5FA) else Color.Black.copy(alpha = 0.6f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = cityName,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) Color.Black else Color.White
            )
            Text(
                text = tempStr,
                fontSize = 9.sp,
                color = if (isSelected) Color.Black.copy(alpha = 0.8f) else Color(0xFF94A3B8)
            )
        }
    }
}

data class CityInfo(val name: String, val latitude: Double, val longitude: Double, val description: String)

@Composable
fun AlertsTab(
    currentCity: String,
    weatherState: WeatherUiState
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column {
                Text(
                    text = "هشدارهای هواشناسی هوشمند",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "پایش آنلاین و سلامت جاده‌ای زاگرس",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        val currentTemp = if (weatherState is WeatherUiState.Success) {
            weatherState.weather.current?.temperature2m ?: 22.0
        } else {
            22.0
        }
        val currentCode = if (weatherState is WeatherUiState.Success) {
            weatherState.weather.current?.weatherCode ?: 0
        } else {
            0
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("🚨", fontSize = 20.sp)
                        Text(
                            text = "وضعیت هشدار فعلی ایستگاه $currentCity",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Divider(color = Color.White.copy(alpha = 0.05f))

                    if (currentCode in listOf(51, 53, 55, 61, 63, 65, 80, 81, 82, 95, 96, 99)) {
                        AlertDetailItem(
                            title = "هشدار بارندگی شدید و لغزندگی جاده‌ها",
                            description = "با توجه به بارش‌های فعال در منطقه کوهستانی زاگرس، عبور از گردنه پاطاق و گردنه اسدآباد نیازمند احتیاط مضاعف و زنجیر چرخ می‌باشد.",
                            severity = "بالا"
                        )
                    } else if (currentTemp >= 32.0) {
                        AlertDetailItem(
                            title = "هشدار تابش اشعه فرابنفش (UV)",
                            description = "دمای بالا در ساعات میانی روز افزایش یافته است. توصیه می‌شود آب کافی مصرف کنید و ترجیحاً از کرم ضد آفتاب و کلاه در فضاهای باز استفاده فرمایید.",
                            severity = "متوسط"
                        )
                    } else {
                        AlertDetailItem(
                            title = "وضعیت جوی کاملاً پایدار و مساعد",
                            description = "هیچ‌گونه هشدار فعال هواشناسی یا ترافیکی جاده‌ای برای منطقه کرمانشاه وجود ندارد. زمان بسیار مناسبی برای گشت و گذار در طبیعت زیبا است.",
                            severity = "سبز"
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "دستورالعمل‌های سلامت کوهستان",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        item {
            AlertInstructionCard(
                emoji = "⛰️",
                title = "طبیعت‌گردی و صعود به قله بیستون",
                text = "قبل از هرگونه حرکت به سمت دیواره یا قله پراو و بیستون، وضعیت ورزش باد در ارتفاعات را بررسی کنید. در صورت احتمال رعد و برق، صعود به شدت ممنوع است."
            )
        }

        item {
            AlertInstructionCard(
                emoji = "🚗",
                title = "محورهای ارتباطی کوهستانی زاگرس",
                text = "مسیر ارتباطی پاوه به مریوان (گردنه ژالانه) مستعد مه شدید و یخبندان‌های غافلگیرکننده است. همواره چراغ‌های مه‌شکن خودرو خود را کنترل کنید."
            )
        }
    }
}

@Composable
fun AlertDetailItem(
    title: String,
    description: String,
    severity: String
) {
    val badgeColor = when (severity) {
        "بالا" -> Color(0xFFF87171) // red
        "متوسط" -> Color(0xFFFBBF24) // amber
        else -> Color(0xFF34D399) // green
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            
            Box(
                modifier = Modifier
                    .background(badgeColor.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = severity,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
            }
        }
        Text(
            text = description,
            fontSize = 12.sp,
            color = Color(0xFF94A3B8),
            lineHeight = 18.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
fun AlertInstructionCard(
    emoji: String,
    title: String,
    text: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f))
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(text = emoji, fontSize = 24.sp)
            Column {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = text,
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8),
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
fun SettingsTab(
    isCelsius: Boolean,
    onToggleUnit: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column {
                Text(
                    text = "تنظیمات برنامه",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "پیکربندی هوش مصنوعی و واحدهای اندازه‌گیری",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        // Units Settings Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "واحدهای دما و نمایشگرها",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "واحد دما (سلسیوس / فارنهایت)",
                                fontSize = 13.sp,
                                color = Color(0xFFE2E8F0)
                            )
                            Text(
                                text = "تغییر سریع فرمت نمایش دما در کل برنامه",
                                fontSize = 10.sp,
                                color = Color(0xFF64748B)
                            )
                        }
                        
                        Switch(
                            checked = isCelsius,
                            onCheckedChange = { onToggleUnit() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF1A1C1E),
                                checkedTrackColor = Color(0xFF60A5FA),
                                uncheckedThumbColor = Color(0xFF64748B),
                                uncheckedTrackColor = Color.White.copy(alpha = 0.1f)
                            )
                        )
                    }
                }
            }
        }

        // API Key Status Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "اتصال به موتور هوش مصنوعی (Gemini API)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    val apiKey = BuildConfig.GEMINI_API_KEY
                    val isConfigured = apiKey.isNotBlank() && apiKey != "MY_GEMINI_API_KEY"

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(text = if (isConfigured) "🟢" else "🟡", fontSize = 16.sp)
                        Text(
                            text = if (isConfigured) "موتور فوق هوشمند آنلاین متصل است" else "موتور آفلاین محلی فعال است",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFE2E8F0)
                        )
                    }

                    Text(
                        text = if (isConfigured) {
                            "برنامه با موفقیت به کلید اختصاصی جمینی متصل گردیده و تحلیل‌های کاملاً پویا ارائه می‌دهد."
                        } else {
                            "برنامه در حال استفاده از سیستم تحلیل آفلاین محلی برای آب و هوای کرمانشاه است. جهت اتصال به هوش برخط، کلید API خود را در پنل Secrets اضافه کنید."
                        },
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // Credits / Culture Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(32.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "دیار اصیل کرمانشاه",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "این نرم‌افزار به صورت اختصاصی با تکیه بر غنای فرهنگی، گویش شیرین و روحیه پهلوانی مردم باصفای کرمانشاه طراحی شده است تا زیباترین تجربه آب و هوایی زاگرس را ارائه کند.",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }
}

fun getPersianTodayDate(): String {
    return try {
        val format = SimpleDateFormat("dd MMMM", Locale("fa", "IR"))
        format.format(Date())
    } catch (e: Exception) {
        "۲۴ مهر"
    }
}
