package org.materialclass.ui


import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppScaffold(
	navigator: AppNavigator,
	authenticated: Boolean,
	route: AppRoute = navigator.current,
	text: (String) -> String,
	viewModel: SchoolViewModel,
	selectedScheduleDay: Int,
	onScheduleDaySelected: (Int) -> Unit,
	snackbarHostState: SnackbarHostState,
	language: AppLanguage,
	theme: ThemeMode,
	selectedSubject: String,
	onSubjectSelected: (String) -> Unit,
	selectedLesson: String,
	onLessonSelected: (String) -> Unit,
	onLanguage: (AppLanguage) -> Unit,
	onTheme: (ThemeMode) -> Unit,
	newGradeNotifications: Boolean,
	onNewGradeNotifications: (Boolean) -> Unit,
	homeworkNotifications: Boolean,
	onHomeworkNotifications: (Boolean) -> Unit,
	backgroundWork: Boolean,
	onBackgroundWork: (Boolean) -> Unit,
	backgroundInterval: Float,
	onBackgroundInterval: (Float) -> Unit,
	onLogout: () -> Unit,
	onBack: () -> Unit = { navigator.back() },
	onSimulateNotification: (org.materialclass.notifications.NotificationCategory) -> org.materialclass.notifications.NotificationRunResult = { org.materialclass.notifications.NotificationRunResult(org.materialclass.notifications.NotificationRunStatus.NO_SESSION) },
) {
	val titleKey = route.titleKey()
	val rootRoutes = primaryRoutes.toList()
	val scrollTarget = remember(route) { ScreenScrollTarget() }
	val scope = rememberCoroutineScope()
	Scaffold(
		topBar = {
			CenterAlignedTopAppBar(
				colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
				title = { Text(text(titleKey)) },
				navigationIcon = {
					if (route !in rootRoutes || !authenticated) {
						IconButton(onClick = clickFeedback(onBack), modifier = Modifier.testTag("back-${route.name}")) {
							Icon(Icons.Default.ArrowBack, contentDescription = text("back"))
						}
					}
				},
				actions = {
					if (route in rootRoutes && authenticated) {
						IconButton(onClick = clickFeedback { navigator.goFrom(route, AppRoute.Profile) {} }) {
							Icon(Icons.Default.AccountCircle, contentDescription = text("profile"))
						}
					}
				},
			)
		},
		bottomBar = {
			if (route in rootRoutes && authenticated) {
				NavigationBar(
					modifier = Modifier.navigationBarsPadding(),
					containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
					tonalElevation = 0.dp,
				) {
					rootRoutes.forEach { itemRoute ->
						NavigationBarItem(
							modifier = Modifier.testTag("tab-${itemRoute.name.lowercase(Locale.ROOT)}").then(
								if (itemRoute == AppRoute.Settings) Modifier.pointerInput(route) {
									awaitEachGesture {
										awaitFirstDown(requireUnconsumed = false)
										val released = withTimeoutOrNull(3000L) { waitForUpOrCancellation(); true } ?: false
										if (!released) navigator.go(AppRoute.Debug)
									}
								} else Modifier,
							),
							selected = route == itemRoute,
							onClick = clickFeedback {
								if (route == itemRoute && route == navigator.current) {
									scope.launch {
										if (route == AppRoute.Settings) scrollTarget.scroll?.animateScrollTo(0)
										else scrollTarget.list?.animateScrollToItem(0)
									}
								} else {
									navigator.goFrom(route, itemRoute) {}
								}
							},
							icon = { Icon(itemRoute.icon(), contentDescription = null) },
							label = { Text(text(itemRoute.labelKey())) },
							colors = NavigationBarItemDefaults.colors(
								selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
								selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
								indicatorColor = MaterialTheme.colorScheme.primaryContainer,
								unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
								unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
							),
						)
					}
				}
			}
		},
		snackbarHost = { SnackbarHost(snackbarHostState) },
	) { padding ->
		CompositionLocalProvider(LocalScreenScrollTarget provides scrollTarget) {
			when (route) {
					AppRoute.Home -> HomeScreen(padding, text, viewModel, navigator, onLessonSelected)
					AppRoute.HomeError -> StateScreen(padding, text, "nav_home", "error_load", "error_load_body") { viewModel.retry(AppRoute.HomeError) }
					AppRoute.HomeEmpty -> StateScreen(padding, text, "nav_home", "empty_day", "empty_day_body") { navigator.goFrom(route, AppRoute.Schedule) {} }
					AppRoute.Schedule -> ScheduleScreen(padding, text, viewModel, navigator, selectedScheduleDay, onScheduleDaySelected, onLessonSelected)
					AppRoute.ScheduleOffline -> StateScreen(padding, text, "week_title", "offline_title", "offline_body") { viewModel.retry(AppRoute.Schedule) }
					AppRoute.LessonDetail -> LessonDetailScreen(padding, text, viewModel, selectedLesson)
					AppRoute.Diary -> DiaryScreen(padding, text, viewModel, navigator, onSubjectSelected)
					AppRoute.SubjectDetail -> SubjectDetailScreen(padding, text, viewModel, selectedSubject, navigator)
					AppRoute.GradeComparison -> GradeComparisonScreen(padding, text, viewModel)
					AppRoute.Debug -> DebugScreen(padding, text, onSimulateNotification)
					AppRoute.Calculator -> CalculatorScreen(padding, text, viewModel, selectedSubject, false)
					AppRoute.CalculatorMissing -> CalculatorScreen(padding, text, viewModel, selectedSubject, true)
					AppRoute.Settings -> SettingsScreen(
						padding,
						text,
						navigator,
						language = language,
						theme = theme,
						newGradeNotifications = newGradeNotifications,
						homeworkNotifications = homeworkNotifications,
						backgroundWork = backgroundWork,
					)
					AppRoute.SettingsLanguage -> ChoiceScreen(padding, text, "language", AppLanguage.entries, language, onLanguage) { text("language_${it.tag}") }
					AppRoute.SettingsTheme -> ChoiceScreen(padding, text, "theme", ThemeMode.entries, theme, onTheme) { mode ->
						val key = if (mode == ThemeMode.BLACK) "theme_amoled" else "theme_${mode.name.lowercase(Locale.ROOT)}"
						text(key)
					}
					AppRoute.SettingsNotifications -> NotificationsScreen(padding, text, newGradeNotifications, onNewGradeNotifications, homeworkNotifications, onHomeworkNotifications)
					AppRoute.SettingsVibration -> VibrationScreen(padding, text)
					AppRoute.BackgroundWork -> BackgroundWorkScreen(padding, text, backgroundWork, onBackgroundWork, backgroundInterval, onBackgroundInterval)
					AppRoute.Profile -> ProfileScreen(padding, text, viewModel, onLogout)
					else -> Unit
			}
		}
	}
}

private fun AppRoute.labelKey(): String = when (this) {
	AppRoute.Home -> "nav_home"
	AppRoute.Diary -> "nav_diary"
	AppRoute.Schedule -> "nav_schedule"
	AppRoute.Settings -> "nav_settings"
	else -> "app_name"
}

internal fun AppRoute.titleKey(): String = when (this) {
	AppRoute.Home, AppRoute.HomeError, AppRoute.HomeEmpty -> "nav_home"
	AppRoute.Diary -> "nav_diary"
	AppRoute.Schedule, AppRoute.ScheduleOffline -> "nav_schedule"
	AppRoute.LessonDetail -> "lesson_title"
	AppRoute.SubjectDetail -> "subject_title"
	AppRoute.GradeComparison -> "grade_comparison"
	AppRoute.Debug -> "debug_title"
	AppRoute.Calculator, AppRoute.CalculatorMissing -> "calculation_title"
	AppRoute.Settings -> "nav_settings"
	AppRoute.SettingsLanguage -> "language"
	AppRoute.SettingsTheme -> "theme"
	AppRoute.SettingsNotifications -> "notifications_title"
	AppRoute.SettingsVibration -> "vibration"
	AppRoute.BackgroundWork -> "background_work"
	AppRoute.Profile -> "profile"
	else -> "app_name"
}

private fun AppRoute.icon(): ImageVector = when (this) {
	AppRoute.Home -> Icons.Default.Home
	AppRoute.Diary -> Icons.Default.MenuBook
	AppRoute.Schedule -> Icons.Default.CalendarMonth
	AppRoute.Settings -> Icons.Default.Settings
	else -> Icons.Default.Home
}
