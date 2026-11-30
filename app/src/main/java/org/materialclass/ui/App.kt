package org.materialclass.ui


import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView


import org.materialclass.api.AppError
import org.materialclass.api.GatewayLoginResult
import org.materialclass.api.LoginCredentials
import org.materialclass.api.RequestCancellation
import org.materialclass.data.SchoolRepository
import org.materialclass.ui.theme.MaterialClassTheme

internal class ScrollPositions {
	private val scrollStates = mutableMapOf<String, ScrollState>()
	private val listStates = mutableMapOf<String, LazyListState>()

	fun scroll(key: String): ScrollState = scrollStates.getOrPut(key) { ScrollState(0) }
	fun list(key: String): LazyListState = listStates.getOrPut(key) { LazyListState() }

	fun clear() {
		scrollStates.clear()
		listStates.clear()
	}

	companion object {
		val Saver = mapSaver<ScrollPositions>(
			save = { positions ->
				buildMap<String, Any> {
					positions.scrollStates.forEach { (key, state) -> put("s:$key", state.value) }
					positions.listStates.forEach { (key, state) -> put("l:$key", arrayListOf(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)) }
				}
			},
			restore = { saved ->
				ScrollPositions().apply {
					saved.forEach { (key, value) ->
						when {
							key.startsWith("s:") -> scrollStates[key.drop(2)] = ScrollState(value as Int)
							key.startsWith("l:") -> {
								val position = value as List<*>
								listStates[key.drop(2)] = LazyListState(position[0] as Int, position[1] as Int)
							}
						}
					}
				}
			},
		)
	}
}

internal class ScreenScrollTarget {
	var scroll: ScrollState? = null
	var list: LazyListState? = null
}

internal val LocalScrollPositions = staticCompositionLocalOf<ScrollPositions?> { null }
internal val LocalScrollRoute = staticCompositionLocalOf { "" }
internal val LocalScreenScrollTarget = staticCompositionLocalOf<ScreenScrollTarget?> { null }

@Composable
internal fun screenScrollState(key: String = "main", contentReady: Boolean = true): ScrollState {
	val temporary = rememberScrollState()
	val positions = LocalScrollPositions.current
	val target = LocalScreenScrollTarget.current
	val state = if (contentReady && positions != null) positions.scroll("${LocalScrollRoute.current}:$key") else temporary
	SideEffect { if (key == "main") target?.scroll = state }
	return state
}

@Composable
internal fun screenListState(contentReady: Boolean = true): LazyListState {
	val temporary = rememberLazyListState()
	val positions = LocalScrollPositions.current
	val target = LocalScreenScrollTarget.current
	val state = if (contentReady && positions != null) positions.list(LocalScrollRoute.current) else temporary
	SideEffect { target?.list = state }
	return state
}

@Composable
fun MaterialClassApp(
	repository: SchoolRepository? = null,
	preferences: AppPreferences? = null,
	loginHandler: (LoginCredentials) -> GatewayLoginResult = { GatewayLoginResult.Failure(AppError.Network) },
	cancellableLoginHandler: ((LoginCredentials, RequestCancellation) -> GatewayLoginResult)? = null,
	startAuthenticated: Boolean = false,
	onClickFeedback: () -> Unit = {},
	onBackgroundSettingsChanged: () -> Unit = {},
	onNotificationSettingsChange: (() -> Unit) -> Unit = { it() },
	onSimulateNotification: (org.materialclass.notifications.NotificationCategory) -> org.materialclass.notifications.NotificationRunResult = { org.materialclass.notifications.NotificationRunResult(org.materialclass.notifications.NotificationRunStatus.NO_SESSION) },
) {
	val context = LocalContext.current
	val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
	val requestNotificationPermission = {
		if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
			notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
	}
	val actualPreferences = preferences ?: remember(context) { AppPreferences(context) }
	val configuration = LocalConfiguration.current
	val language = AppLanguage.entries.firstOrNull { it.tag == configuration.locales[0].language } ?: AppLanguage.RU
	var theme by remember(actualPreferences) { mutableStateOf(actualPreferences.theme()) }
	var newGradeNotifications by remember(actualPreferences) { mutableStateOf(actualPreferences.newGradeNotifications()) }
	var homeworkNotifications by remember(actualPreferences) { mutableStateOf(actualPreferences.homeworkNotifications()) }
	var backgroundWork by remember(actualPreferences) { mutableStateOf(actualPreferences.backgroundWork()) }
	var backgroundInterval by remember(actualPreferences) { mutableStateOf(actualPreferences.backgroundInterval()) }
	val navigator = remember { AppNavigator(if (startAuthenticated) AppRoute.Home else AppRoute.Login) }
	val scrollPositions = rememberSaveable(saver = ScrollPositions.Saver) { ScrollPositions() }
	val viewModel = remember(repository, loginHandler, cancellableLoginHandler) {
		SchoolViewModel(
			repository = repository,
			loginHandler = loginHandler,
			initialGradesPeriod = actualPreferences.gradesPeriod(),
			onGradesPeriod = { period -> onNotificationSettingsChange { actualPreferences.setGradesPeriod(period) } },
			cancellableLoginHandler = cancellableLoginHandler,
		)
	}
	var selectedSubject by rememberSaveable { mutableStateOf("") }
	var selectedLesson by rememberSaveable { mutableStateOf("") }
	var selectedScheduleDay by rememberSaveable { mutableIntStateOf((java.time.LocalDate.now().dayOfWeek.value - 1).takeIf { it < 5 } ?: 0) }
	val text: (String) -> String = remember(context, configuration) {
		val values = HashMap<String, String>()
		return@remember { key: String ->
			values.getOrPut(key) {
				context.resources.getIdentifier(key, "string", context.packageName)
					.takeIf { it != 0 }
					?.let(context::getString)
					?: key
			}
		}
	}
	val snackbarHostState = remember { SnackbarHostState() }
	var backLayout by remember { mutableStateOf<PredictiveBackLayout?>(null) }
	var authenticated by remember { mutableStateOf(startAuthenticated) }
	val currentRoute = navigator.current
	val secondaryRoute = currentRoute !in loginRoutes && (currentRoute !in primaryRoutes || !authenticated)
	BackHandler(enabled = authenticated && currentRoute in primaryRoutes && currentRoute != AppRoute.Home) {
		navigator.handlePrimaryBack()
	}
	PredictiveBackHandler(enabled = secondaryRoute && navigator.canGoBack()) { events ->
		try {
			events.collect { event -> backLayout?.setPredictiveProgress(event.progress) }
			backLayout?.commitPredictiveBack()
		} catch (_: kotlinx.coroutines.CancellationException) {
			backLayout?.cancelPredictiveBack()
		}
	}
	LaunchedEffect(viewModel.loginState) {
		if (viewModel.loginState == LoginUiState.Confirmed) {
			authenticated = true
			navigator.reset(AppRoute.Home)
		}
	}

	MaterialClassTheme(theme) {
		val backgroundColor = MaterialTheme.colorScheme.background.toArgb()
		val previousRoute = navigator.previousOrNull()
		val renderRoute: @Composable (AppRoute) -> Unit = { route ->
			val scrollRoute = when (route) {
				AppRoute.SubjectDetail, AppRoute.Calculator, AppRoute.CalculatorMissing -> "${route.name}:$selectedSubject"
				AppRoute.LessonDetail -> "${route.name}:$selectedLesson"
				else -> route.name
			}
			CompositionLocalProvider(
				LocalClickFeedback provides onClickFeedback,
				LocalScrollPositions provides scrollPositions,
				LocalScrollRoute provides scrollRoute,
			) {
				if (route in loginRoutes) {
					LoginFlow(text, viewModel) { navigator.goFrom(route, AppRoute.Settings) {} }
				} else {
					AppScaffold(
						navigator = navigator,
						authenticated = authenticated,
						route = route,
						text = text,
						viewModel = viewModel,
						selectedScheduleDay = selectedScheduleDay,
						onScheduleDaySelected = { selectedScheduleDay = it },
						snackbarHostState = snackbarHostState,
						language = language,
						theme = theme,
						selectedSubject = selectedSubject,
						onSubjectSelected = { selectedSubject = it },
						selectedLesson = selectedLesson,
						onLessonSelected = { selectedLesson = it },
						onLanguage = { actualPreferences.setLanguage(it) },
						onTheme = { theme = it; actualPreferences.setTheme(it) },
						newGradeNotifications = newGradeNotifications,
						onNewGradeNotifications = { newGradeNotifications = it; onNotificationSettingsChange { actualPreferences.setNewGradeNotifications(it) }; if (it) requestNotificationPermission() },
						homeworkNotifications = homeworkNotifications,
						onHomeworkNotifications = { homeworkNotifications = it; onNotificationSettingsChange { actualPreferences.setHomeworkNotifications(it) }; if (it) requestNotificationPermission() },
						backgroundWork = backgroundWork,
						onBackgroundWork = { backgroundWork = it; onNotificationSettingsChange { actualPreferences.setBackgroundWork(it) }; onBackgroundSettingsChanged() },
						backgroundInterval = backgroundInterval,
						onBackgroundInterval = { backgroundInterval = it; actualPreferences.setBackgroundInterval(it); onBackgroundSettingsChanged() },
						onLogout = { scrollPositions.clear(); authenticated = false; viewModel.logout(); navigator.reset(AppRoute.Login) },
						onBack = { if (backLayout != null) backLayout?.commitPredictiveBack() else navigator.back() },
						onSimulateNotification = onSimulateNotification,
					)
				}
			}
		}
		AndroidView(
			modifier = Modifier.fillMaxSize(),
			factory = { PredictiveBackLayout(it).also { backLayout = it } },
			update = { layout ->
				layout.updateLayers(
					backgroundColor = backgroundColor,
					gestureEnabled = secondaryRoute && navigator.canGoBack() && previousRoute != null,
					previousRoute = previousRoute,
					currentRoute = currentRoute,
					previousContent = previousRoute?.let { route -> { renderRoute(route) } },
					currentContent = { renderRoute(currentRoute) },
					onClose = { navigator.back() },
				)
			},
		)
	}
}
