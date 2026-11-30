package org.materialclass.ui

import org.materialclass.diagnostics.DiaryDiagnostics
import org.materialclass.diagnostics.DiaryOutcome
import org.materialclass.diagnostics.DiaryStage

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import org.materialclass.api.AppError
import org.materialclass.api.GatewayLoginResult
import org.materialclass.api.GatewayReadResult
import org.materialclass.api.LoginCredentials
import org.materialclass.api.RequestCancellation
import org.materialclass.data.DataState
import org.materialclass.data.DateRange
import org.materialclass.data.DiaryModel
import org.materialclass.data.GradeSchedule
import org.materialclass.data.GradeSubject
import org.materialclass.data.GradesModel
import org.materialclass.data.JournalGradesModel
import org.materialclass.data.ProfileModel
import org.materialclass.data.ScheduleDay
import org.materialclass.data.ScheduleLesson
import org.materialclass.data.ScheduleModel
import org.materialclass.data.SchoolRepository

enum class AppRoute {
	Login,
	LoginLoading,
	LoginInvalid,
	LoginTwoFactor,
	LoginConnectionError,
	Home,
	HomeError,
	HomeEmpty,
	Schedule,
	ScheduleOffline,
	LessonDetail,
	Diary,
	SubjectDetail,
	GradeComparison,
	Debug,
	Calculator,
	CalculatorMissing,
	Settings,
	SettingsLanguage,
	SettingsTheme,
	SettingsNotifications,
	SettingsVibration,
	BackgroundWork,
	Profile,
}

class AppNavigator(start: AppRoute) {
	private val stack = mutableListOf(start)
	private var route by mutableStateOf(start)
	val current: AppRoute
		get() = route

	fun goFrom(source: AppRoute, next: AppRoute, beforeNavigate: () -> Unit) {
		if (current != source || current == next) return
		beforeNavigate()
		go(next)
	}

	fun go(next: AppRoute) {
		if (current == next) return
		if (next in primaryRoutes && stack.first() !in loginRoutes) {
			stack.clear()
			stack += next
		} else {
			stack += next
		}
		route = next
	}

	fun back(): Boolean {
		if (stack.size == 1) return false
		stack.removeAt(stack.lastIndex)
		route = stack.last()
		return true
	}

	fun canGoBack(): Boolean = stack.size > 1

	fun previousOrNull(): AppRoute? = stack.getOrNull(stack.lastIndex - 1)

	fun handlePrimaryBack(): Boolean {
		if (current !in primaryRoutes || current == AppRoute.Home) return false
		stack.clear()
		stack += AppRoute.Home
		route = AppRoute.Home
		return true
	}

	fun reset(next: AppRoute) {
		stack.clear()
		stack += next
		route = next
	}

}

internal val primaryRoutes = listOf(AppRoute.Home, AppRoute.Diary, AppRoute.Schedule, AppRoute.Settings)

enum class AppLanguage(val tag: String) {
	RU("ru"),
	KK("kk"),
	EN("en"),
}

enum class ThemeMode {
	SYSTEM,
	LIGHT,
	DARK,
	BLACK,
}

internal fun displayNameFromFullName(fullName: String?): String? = fullName
	?.trim()
	?.split(Regex("\\s+"))
	?.getOrNull(1)
	?.takeIf { it.isNotBlank() }
	?.lowercase(Locale.ROOT)
	?.replaceFirstChar { it.titlecase(Locale.ROOT) }

internal fun normalizedFullName(fullName: String?): String? = fullName
	?.trim()
	?.split(Regex("\\s+"))
	?.filter(String::isNotBlank)
	?.joinToString(" ") { part -> part.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) } }
	?.takeIf(String::isNotBlank)

enum class DataStateKind {
	Loading,
	Ready,
	Empty,
	Offline,
	Stale,
	Error,
	Unsupported,
}

enum class UiContent {
	Loading,
	Ready,
	Empty,
	Offline,
	Stale,
	Error,
	Unsupported,
	;

	companion object {
		fun from(kind: DataStateKind): UiContent = when (kind) {
			DataStateKind.Loading -> Loading
			DataStateKind.Ready -> Ready
			DataStateKind.Empty -> Empty
			DataStateKind.Offline -> Offline
			DataStateKind.Stale -> Stale
			DataStateKind.Error -> Error
			DataStateKind.Unsupported -> Unsupported
		}
	}

	fun toKind(): DataStateKind = when (this) {
		Loading -> DataStateKind.Loading
		Ready -> DataStateKind.Ready
		Empty -> DataStateKind.Empty
		Offline -> DataStateKind.Offline
		Stale -> DataStateKind.Stale
		Error -> DataStateKind.Error
		Unsupported -> DataStateKind.Unsupported
	}
}

class AppPreferences(context: Context) {
	private val preferences: SharedPreferences = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

	fun language(): AppLanguage = runCatching {
		AppLanguage.valueOf(preferences.getString(LANGUAGE, AppLanguage.RU.name) ?: AppLanguage.RU.name)
	}.getOrDefault(AppLanguage.RU)

	fun theme(): ThemeMode = runCatching {
		ThemeMode.valueOf(preferences.getString(THEME, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
	}.getOrDefault(ThemeMode.SYSTEM)

	fun newGradeNotifications(): Boolean = preferences.getBoolean(NEW_GRADE_NOTIFICATIONS, false)
	fun homeworkNotifications(): Boolean = preferences.getBoolean(HOMEWORK_NOTIFICATIONS, false)
	fun gradesPeriod(): String = preferences.getString(GRADES_PERIOD, "1")?.takeIf { it in listOf("1", "2", "3", "4") } ?: "1"
	fun setGradesPeriod(value: String) { preferences.edit().putString(GRADES_PERIOD, value).apply() }
	fun backgroundWork(): Boolean = preferences.getBoolean(BACKGROUND_WORK, false)
	fun vibrationEnabled(): Boolean = preferences.getBoolean("vibration.enabled", false)
	fun vibrationStrength(): Int = preferences.getInt("vibration.strength", 96).coerceIn(1, 255)
	fun setVibrationEnabled(value: Boolean) { preferences.edit().putBoolean("vibration.enabled", value).apply() }
	fun setVibrationStrength(value: Int) { preferences.edit().putInt("vibration.strength", value.coerceIn(1, 255)).apply() }
	fun backgroundInterval(): Float = preferences.getInt(BACKGROUND_INTERVAL, 30).toFloat()
	fun setLanguage(value: AppLanguage) { preferences.edit().putString(LANGUAGE, value.name).apply() }
	fun setTheme(value: ThemeMode) { preferences.edit().putString(THEME, value.name).apply() }
	fun setNewGradeNotifications(value: Boolean) { preferences.edit().putBoolean(NEW_GRADE_NOTIFICATIONS, value).apply() }
	fun setHomeworkNotifications(value: Boolean) { preferences.edit().putBoolean(HOMEWORK_NOTIFICATIONS, value).apply() }
	fun setBackgroundWork(value: Boolean) { preferences.edit().putBoolean(BACKGROUND_WORK, value).apply() }
	fun setBackgroundInterval(value: Float) { preferences.edit().putInt(BACKGROUND_INTERVAL, value.toInt()).apply() }

	private companion object {
		const val NAME = "materialclass.settings"
		const val LANGUAGE = "language"
		const val THEME = "theme"
		const val NEW_GRADE_NOTIFICATIONS = "notifications.new-grade"
		const val HOMEWORK_NOTIFICATIONS = "notifications.homework"
		const val GRADES_PERIOD = "grades.period"
		const val BACKGROUND_WORK = "background-work.enabled"
		const val BACKGROUND_INTERVAL = "background-work.interval"
	}
}

class SchoolViewModel(
	private val repository: SchoolRepository? = null,
	private val loginHandler: (LoginCredentials) -> GatewayLoginResult = { GatewayLoginResult.Failure(AppError.Network) },
	initialGradesPeriod: String = "1",
	private val onGradesPeriod: (String) -> Unit = {},
	private val cancellableLoginHandler: ((LoginCredentials, RequestCancellation) -> GatewayLoginResult)? = null,
) {
	fun gradeComparison(uuid: String, type: String): org.materialclass.api.GatewayReadResult<org.materialclass.data.GradeComparison> =
		repository?.gradeComparison(uuid, type) ?: org.materialclass.api.GatewayReadResult.Failure(AppError.LoginRequired)
	suspend fun refreshGradeComparison(selection: Pair<String, String>?): GatewayReadResult<org.materialclass.data.GradeComparison>? {
		if (selection == null) return GatewayReadResult.Empty
		return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
			gradeComparison(selection.first, selection.second)
		}
	}

	private val io = Executors.newCachedThreadPool()
	private var loginRequest = 0L
	private var loginCancellation: RequestCancellation? = null
	private var loginTask: java.util.concurrent.Future<*>? = null
	private var scheduleRequest = 0L
	private var diaryRequest = 0L
	private var scheduleRange: DateRange? = null
	private var scheduleGradesRequest = 0L
	private var gradesRequest = 0L
	private var diaryPeriods: org.materialclass.api.GatewayReadResult<org.materialclass.data.PeriodsModel>? = null
	private var initialQuarterPending = true
	var loginState: LoginUiState by mutableStateOf(LoginUiState.Ready)
		private set

	var scheduleState: DataState<ScheduleModel>? by mutableStateOf(null)
		private set
	var diaryState: DataState<DiaryModel>? by mutableStateOf(null)
		private set
	var profileState: DataState<ProfileModel>? by mutableStateOf(null)
		private set
	var gradesState: DataState<GradesModel>? by mutableStateOf(null)
		private set
	var scheduleGradesState: DataState<JournalGradesModel>? by mutableStateOf(null)
		private set
	var gradesPeriod: String by mutableStateOf(initialGradesPeriod)
		private set
	var comparisonSelection: Pair<String, String>? by mutableStateOf(null)
		private set
	var quarterNotStarted by mutableStateOf(false)
		private set

	fun selectComparison(uuid: String, type: String) {
		comparisonSelection = uuid to type
	}

	private fun week(offset: Int = 0, nextWeekOnWeekend: Boolean = false): DateRange {
			val today = LocalDate.now()
			val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
				.plusWeeks(if (nextWeekOnWeekend && today.dayOfWeek.value >= 6) 1 else 0)
			val shiftedMonday = monday.plusWeeks(offset.toLong())
			return DateRange(shiftedMonday, shiftedMonday.plusDays(6))
		}

	fun login(login: String, password: String) {
		if (login.isBlank() || password.isBlank() || loginState == LoginUiState.Loading) return
		loginState = LoginUiState.Loading
		val request = ++loginRequest
		val cancellation = RequestCancellation()
		loginCancellation = cancellation
		loginTask = io.submit {
			val next = try {
				when (val result = cancellableLoginHandler?.invoke(LoginCredentials(login.trim(), password), cancellation)
					?: loginHandler(LoginCredentials(login.trim(), password))) {
					is GatewayLoginResult.Success -> LoginUiState.Confirmed
					is GatewayLoginResult.Failure -> when (result.error) {
						AppError.InvalidCredentials -> LoginUiState.InvalidCredentials
						AppError.DisallowedRole, AppError.IdentityNotConfirmed, AppError.Forbidden -> LoginUiState.AccessDenied
						AppError.UnsupportedContract -> LoginUiState.Unsupported
						else -> LoginUiState.ConnectionError
					}
				}
			} catch (_: java.util.concurrent.CancellationException) {
				return@submit
			} catch (_: InterruptedException) {
				Thread.currentThread().interrupt()
				return@submit
			} catch (_: Exception) {
				LoginUiState.ConnectionError
			}
			android.os.Handler(android.os.Looper.getMainLooper()).post {
				if (request == loginRequest && !cancellation.isCancelled) {
					loginCancellation = null
					loginTask = null
					loginState = next
				}
			}
			Unit
		}
	}

	fun cancelLogin() {
		if (loginState != LoginUiState.Loading) return
		loginRequest++
		loginCancellation?.cancel()
		loginCancellation = null
		loginTask?.cancel(true)
		loginTask = null
		loginState = LoginUiState.Ready
	}

	@Volatile private var lastWeekOffset = 0

	fun loadSchedule(weekOffset: Int = 0) {
		lastWeekOffset = weekOffset
		val source = repository ?: run { scheduleState = null; return }
		val range = week(weekOffset, nextWeekOnWeekend = true)
		scheduleRange = range
		val request = ++scheduleRequest
		val gradeRequest = ++scheduleGradesRequest
		scheduleGradesState = null
		source.observeJournal(range).observe { state ->
			android.os.Handler(android.os.Looper.getMainLooper()).post {
				if (scheduleGradesRequest == gradeRequest) scheduleGradesState = state
			}
		}
		val observation = source.observeSchedule(range)
		observation.observe { state ->
			android.os.Handler(android.os.Looper.getMainLooper()).post {
				if (scheduleRequest == request) scheduleState = state
			}
		}
		io.execute { source.loadSchedule(range) }
		io.execute { source.loadJournal(range) }
	}

	suspend fun refreshSchedule(weekOffset: Int = 0) {
		refreshScheduleNetwork(weekOffset)
	}

	private suspend fun refreshScheduleNetwork(weekOffset: Int = 0) {
		val source = repository ?: return
		val range = week(weekOffset, nextWeekOnWeekend = true)
		kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
			source.refreshSchedule(range)
			source.refreshJournal(range)
		}
	}

	suspend fun refreshHome() {
		refreshSchedule(lastWeekOffset)
		refreshProfile()
	}

	fun loadDiary() {
		val source = repository ?: run { diaryState = null; return }
		val range = scheduleRange ?: week()
		val request = ++diaryRequest
		val observation = source.observeDiary(range)
		observation.observe { state ->
			android.os.Handler(android.os.Looper.getMainLooper()).post {
				if (diaryRequest == request) diaryState = state
			}
		}
		io.execute { source.loadDiary(range) }
	}

	fun loadGrades(period: String = gradesPeriod) {
		DiaryDiagnostics.record(DiaryStage.LOAD, DiaryOutcome.START)
		if (period != gradesPeriod) return
		val source = repository ?: run { gradesState = null; return }
		val request = ++gradesRequest
		quarterNotStarted = false
		gradesState = source.observeGrades(period).current
		val cachedPeriods = diaryPeriods
		if (!initialQuarterPending && cachedPeriods != null &&
			org.materialclass.notifications.SelectedPeriodRange.resolve(period, cachedPeriods)?.let { LocalDate.now().isBefore(it.start) } == true
		) {
			quarterNotStarted = true
			return
		}
		fun observeAndLoad(selected: String) {
			source.observeGrades(selected).observe { state ->
				android.os.Handler(android.os.Looper.getMainLooper()).post {
					if (gradesRequest == request && gradesPeriod == selected && !quarterNotStarted) gradesState = state
				}
			}
			io.execute { source.loadGrades(selected) }
		}
		observeAndLoad(period)
		io.execute {
			val periods = cachedPeriods ?: source.diaryPeriods()
			android.os.Handler(android.os.Looper.getMainLooper()).post {
				if (gradesRequest != request || gradesPeriod != period) return@post
				if (periods is org.materialclass.api.GatewayReadResult.Success) diaryPeriods = periods
				val currentPeriod = if (initialQuarterPending) org.materialclass.notifications.SelectedPeriodRange.current(periods, LocalDate.now()) else null
				if (currentPeriod != null) initialQuarterPending = false
				val selected = currentPeriod ?: period
				if (selected != gradesPeriod) {
					gradesPeriod = selected
					gradesState = source.observeGrades(selected).current
					onGradesPeriod(selected)
				}
				val range = org.materialclass.notifications.SelectedPeriodRange.resolve(selected, periods)
				if (range != null && LocalDate.now().isBefore(range.start)) {
					quarterNotStarted = true
					return@post
				}
				if (selected != period) observeAndLoad(selected)
			}
		}
	}

	suspend fun refreshGrades() {
		refreshGradesForPeriod(gradesPeriod)
	}

	suspend fun refreshProfile() {
		val source = repository ?: return
		kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.refreshProfile() }
	}

	fun selectGradesPeriod(period: String) {
		if (period !in listOf("1", "2", "3", "4") || period == gradesPeriod) return
		initialQuarterPending = false
		gradesPeriod = period
		onGradesPeriod(period)
		loadGrades(period)
	}

	fun loadProfile() {
		val source = repository ?: run { profileState = null; return }
		val observation = source.observeProfile()
		observation.observe { profileState = it }
		io.execute { source.loadProfile() }
	}

	fun retry(route: AppRoute) {
		when (route) {
			AppRoute.HomeError, AppRoute.HomeEmpty, AppRoute.Schedule, AppRoute.ScheduleOffline -> io.execute { kotlinx.coroutines.runBlocking { refreshSchedule(lastWeekOffset) } }
			AppRoute.Diary, AppRoute.SubjectDetail, AppRoute.Calculator, AppRoute.CalculatorMissing -> io.execute { kotlinx.coroutines.runBlocking { refreshGradesForPeriod(gradesPeriod) } }
			AppRoute.Profile -> io.execute { kotlinx.coroutines.runBlocking { refreshProfile() } }
			else -> Unit
		}
	}

	private suspend fun refreshGradesForPeriod(period: String = gradesPeriod) {
		val source = repository ?: return
		kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.refreshGrades(period) }
	}

	fun logout() {
		cancelLogin()
		loginRequest++
		scheduleRequest++
		diaryRequest++
		scheduleGradesRequest++
		gradesRequest++
		diaryPeriods = null
		initialQuarterPending = true
		quarterNotStarted = false
		repository?.logout()
		scheduleState = null
		diaryState = null
		profileState = null
		gradesState = null
		scheduleGradesState = null
	}

	fun resetLogin() {
		if (loginState == LoginUiState.Loading) cancelLogin()
		else loginState = LoginUiState.Ready
	}
}

sealed interface LoginUiState {
	data object Ready : LoginUiState
	data object Loading : LoginUiState
	data object Confirmed : LoginUiState
	data object InvalidCredentials : LoginUiState
	data object AccessDenied : LoginUiState
	data object ConnectionError : LoginUiState
	data object Unsupported : LoginUiState
}
internal fun <T> DataState<T>?.toUiState(): UiContent = when (this) {
	null -> UiContent.Unsupported
	is DataState.Loading -> UiContent.Loading
	is DataState.Ready -> UiContent.Ready
	is DataState.Empty -> UiContent.Empty
	is DataState.Offline -> if (snapshot == null) UiContent.Offline else UiContent.Stale
	is DataState.Stale -> UiContent.Stale
	is DataState.Error -> if (error == AppError.UnsupportedContract) UiContent.Unsupported else UiContent.Error
}

internal fun <T> DataState<T>?.readyValue(): T? = when (this) {
	is DataState.Ready -> snapshot.value
	is DataState.Stale -> snapshot.value
	is DataState.Offline -> snapshot?.value
	is DataState.Error -> snapshot?.value
	else -> null
}

internal fun completedLessonCount(lessons: List<ScheduleLesson>, now: LocalTime = LocalTime.now()): Int =
	lessons.count { lesson ->
		val end = lesson.timeslot
			?.takeIf { '-' in it }
			?.substringAfterLast('-')
			?.trim()
			?.takeIf { it.matches(Regex("\\d{1,2}:\\d{2}")) }
			?.let { runCatching { LocalTime.parse(it, DateTimeFormatter.ofPattern("H:mm")) }.getOrNull() }
		end != null && now >= end
	}

internal fun lessonDayProgress(lessons: List<ScheduleLesson>, now: LocalTime = LocalTime.now()): Float {
	if (lessons.isEmpty()) return 0f
	val formatter = DateTimeFormatter.ofPattern("H:mm")
	return (lessons.sumOf { lesson ->
		val times = lesson.timeslot?.split('-')
		val start = times?.getOrNull(0)?.trim()?.let { runCatching { LocalTime.parse(it, formatter) }.getOrNull() }
		val end = times?.getOrNull(1)?.trim()?.let { runCatching { LocalTime.parse(it, formatter) }.getOrNull() }
		if (start == null || end == null || end <= start) 0.0
		else ((now.toSecondOfDay() - start.toSecondOfDay()).toDouble() / (end.toSecondOfDay() - start.toSecondOfDay())).coerceIn(0.0, 1.0)
	} / lessons.size).toFloat()
}

internal fun isWeekend(date: LocalDate = LocalDate.now()): Boolean =
	date.dayOfWeek in setOf(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY)

internal fun gradeForLesson(grades: GradesModel?, lesson: ScheduleLesson): GradeSchedule? =
	lesson.uuid?.takeIf(String::isNotBlank)?.let { uuid -> grades?.subjects.orEmpty()
		.asSequence()
		.flatMap { it.schedules.asSequence() }
		.firstOrNull { it.uuid == uuid }
	}

internal fun journalGradeForLesson(journal: JournalGradesModel?, lesson: ScheduleLesson): GradeSchedule? {
	val uuid = lesson.uuid?.takeIf(String::isNotBlank) ?: return null
	val grade = journal?.grades?.firstOrNull { it.scheduleUuid == uuid } ?: return null
	return GradeSchedule(uuid, null, null, grade.markMax?.toIntOrNull(), null, grade.mark, grade.attendance, grade.sor, grade.sorMax, grade.soch, grade.sochMax)
}

internal fun stableItemKey(kind: String, index: Int, identity: String?): String =
	identity?.takeIf(String::isNotBlank)?.let { "$kind:$it" } ?: "$kind:index:$index"

internal fun scheduleLessonStableKeys(lessons: List<ScheduleLesson>, scope: String = ""): List<String> {
	val keys = uniqueStableKeys("lesson", lessons.map(::scheduleLessonIdentity))
	return keys.map { key -> if (scope.isBlank()) key else "day:$scope:$key" }
}

internal data class LessonRow(
	val stableKey: String,
	val timeslot: String,
	val label: String,
	val cabinet: String?,
	val type: String?,
	val homework: String?,
)

internal fun scheduleLessonRows(lessons: List<ScheduleLesson>, scope: String = ""): List<LessonRow> {
	val keys = scheduleLessonStableKeys(lessons, scope)
	return lessons.mapIndexed { index, lesson ->
		LessonRow(
			stableKey = keys[index],
			timeslot = lesson.timeslot.orEmpty(),
			label = lesson.label.orEmpty(),
			cabinet = lesson.cabinet?.trim()?.takeUnless { it.equals("regular", ignoreCase = true) }?.takeIf(String::isNotBlank),
			type = lesson.type?.takeIf(String::isNotBlank),
			homework = lesson.homework?.takeIf(String::isNotBlank),
		)
	}
}

internal fun scheduleDayScope(day: ScheduleDay): String =
	day.dateLabel?.takeIf(String::isNotBlank)
		?: day.lessons.joinToString(";") { lesson -> scheduleLessonIdentity(lesson) }
			.takeIf(String::isNotBlank)
		?: "empty-day"

internal fun findScheduleLesson(days: List<ScheduleDay>, selected: String): ScheduleLesson? {
	days.forEach { day ->
		val scope = scheduleDayScope(day)
		val keys = scheduleLessonStableKeys(day.lessons, scope)
		for (index in day.lessons.indices) {
			val lesson = day.lessons[index]
			if (lesson.uuid == selected || keys[index] == selected) return lesson
		}
	}
	return null
}

internal fun gradeSubjectStableKeys(subjects: List<GradeSubject>): List<String> =
	uniqueStableKeys("subject", subjects.map(::gradeSubjectIdentity))

internal enum class AssessmentKind {
	Numeric,
	Credit,
	Fail,
	Absent,
	Excused,
	Empty,
}

internal fun assessmentKind(value: String?, scoreType: String? = null): AssessmentKind {
	val normalizedValue = value?.trim()?.lowercase(Locale.ROOT).orEmpty()
	val normalizedType = scoreType?.trim()?.lowercase(Locale.ROOT).orEmpty()
	return when {
		normalizedValue.isBlank() -> AssessmentKind.Empty
		normalizedValue == "н" -> AssessmentKind.Absent
		normalizedValue in setOf("б", "п") -> AssessmentKind.Excused
		normalizedValue.contains("незач") || normalizedValue.contains("не зач") || normalizedValue in setOf("fail", "failed", "not_pass") -> AssessmentKind.Fail
		normalizedValue.contains("зач") || normalizedValue in setOf("pass", "passed", "credit") -> AssessmentKind.Credit
		normalizedType in setOf("credit", "pass_fail", "pass-fail", "offset") -> if (normalizedValue.contains("незач") || normalizedValue.contains("не зач") || normalizedValue in setOf("fail", "failed", "not_pass")) AssessmentKind.Fail else AssessmentKind.Credit
		else -> AssessmentKind.Numeric
	}
}

internal fun specialGradeHue(kind: AssessmentKind): Float? = when (kind) {
	AssessmentKind.Absent -> 0f
	AssessmentKind.Excused -> 120f
	else -> null
}

internal fun attendanceMark(attendance: String?, score: String?): String? =
	attendance?.trim()?.takeIf {
		assessmentKind(it) in setOf(AssessmentKind.Absent, AssessmentKind.Excused) && !it.equals(score?.trim(), ignoreCase = true)
	}

internal fun isCreditSubject(subject: GradeSubject): Boolean =
	subject.scoreType?.trim()?.lowercase(Locale.ROOT) in setOf("credit", "pass_fail", "pass-fail", "offset") ||
	assessmentKind(subject.finalScore, subject.scoreType) in setOf(AssessmentKind.Credit, AssessmentKind.Fail) ||
		subject.schedules.any { assessmentKind(it.score, subject.scoreType) in setOf(AssessmentKind.Credit, AssessmentKind.Fail) }

internal fun effectiveFinalScore(subject: GradeSubject): String? =
	subject.finalScore?.takeIf { it.isNotBlank() }
		?: if (isCreditSubject(subject)) null else org.materialclass.grades.GradeCalculator.calculate(gradeComponents(subject.schedules)).grade?.toString()

internal fun gradeHue(percent: Double): Float {
	if (!percent.isFinite()) return 0f
	val score = percent.coerceIn(0.0, 100.0)
	return when {
		score <= 40.0 -> (score * 0.375).toFloat()
		score <= 50.0 -> (15.0 + (score - 40.0) * 3.0).toFloat()
		score <= 60.0 -> (45.0 + (score - 50.0) * 1.5).toFloat()
		score <= 70.0 -> (60.0 + (score - 60.0) * 3.0).toFloat()
		else -> (90.0 + (score - 70.0)).toFloat()
	}
}

internal fun gradeHueForMark(value: String?, maximum: Double? = null): Float? {
	val mark = value?.substringBefore('/')?.trim()?.toDoubleOrNull() ?: return null
	val max = maximum ?: value.substringAfter('/', "").toDoubleOrNull() ?: 10.0
	if (!mark.isFinite() || !max.isFinite() || max <= 0.0 || mark < 0.0) return null
	return gradeHue(mark * 100.0 / max)
}

internal fun gradeColorHue(value: String?, scoreType: String?, maximum: Double? = null): Float? =
	if (assessmentKind(value, scoreType) == AssessmentKind.Numeric) gradeHueForMark(value, maximum) else null

internal fun finalGradeColorHue(value: String?, scoreType: String?): Float? {
	if (assessmentKind(value, scoreType) != AssessmentKind.Numeric) return null
	return when (value?.trim()?.toDoubleOrNull()) {
		1.0 -> 0f
		2.0 -> 30f
		3.0 -> 60f
		4.0 -> 90f
		5.0 -> 120f
		else -> gradeColorHue(value, scoreType, 5.0)
	}
}

internal fun assessmentText(value: String?, scoreType: String?, credit: String, fail: String, noData: String): String = when (assessmentKind(value, scoreType)) {
	AssessmentKind.Credit -> credit
	AssessmentKind.Fail -> fail
	AssessmentKind.Empty -> noData
	AssessmentKind.Numeric, AssessmentKind.Absent, AssessmentKind.Excused -> value.orEmpty()
}

internal fun assessmentWithMaximum(value: String?, scoreType: String?, maximum: String?, credit: String, fail: String, noData: String): String {
	val display = assessmentText(value, scoreType, credit, fail, noData)
	return if (assessmentKind(value, scoreType) == AssessmentKind.Numeric && !maximum.isNullOrBlank() && '/' !in display) "$display/$maximum" else display
}

@Composable
internal fun assessmentColor(value: String?, scoreType: String?): androidx.compose.ui.graphics.Color = when (assessmentKind(value, scoreType)) {
	AssessmentKind.Credit -> androidx.compose.material3.MaterialTheme.colorScheme.primary
	AssessmentKind.Fail -> androidx.compose.material3.MaterialTheme.colorScheme.error
	else -> androidx.compose.material3.MaterialTheme.colorScheme.onSurface
}

internal const val INTERACTIVE_FRAME_BUDGET_MS = 8.3f

internal val interactiveScreenFrameBudgets: Map<AppRoute, Float> by lazy {
	AppRoute.entries.associateWith { INTERACTIVE_FRAME_BUDGET_MS }
}

internal data class SubjectRow(
	val stableKey: String,
	val subjectName: String?,
	val name: String,
	val finalScore: String,
	val quarter1: String,
	val quarter2: String,
	val quarter3: String,
	val quarter4: String,
)

internal fun gradeSubjectRows(subjects: List<GradeSubject>, unknown: String, noData: String): List<SubjectRow> {
	val keys = gradeSubjectStableKeys(subjects)
	return subjects.mapIndexed { index, subject ->
		SubjectRow(
			stableKey = keys[index],
			subjectName = subject.subjectName,
			name = subject.subjectName ?: unknown,
			finalScore = effectiveFinalScore(subject) ?: noData,
			quarter1 = subject.quarter1 ?: noData,
			quarter2 = subject.quarter2 ?: noData,
			quarter3 = subject.quarter3 ?: noData,
			quarter4 = subject.quarter4 ?: noData,
		)
	}
}

internal data class SubjectDetailRow(
	val title: String,
	val finalGrade: String,
	val scheduleRows: List<GradeScheduleRow>,
	val hasSchedules: Boolean,
)

internal fun findGradeSubject(subjects: List<GradeSubject>, selected: String): GradeSubject? {
	val keys = gradeSubjectStableKeys(subjects)
	return subjects.indices.firstOrNull { index ->
		keys[index] == selected || subjects[index].subjectName == selected
	}?.let(subjects::get)
}

internal fun gradeSubjectDetailRow(subject: GradeSubject, unknown: String, noData: String): SubjectDetailRow =
	SubjectDetailRow(
		title = subject.subjectName.orEmpty(),
		finalGrade = effectiveFinalScore(subject) ?: noData,
		scheduleRows = gradeScheduleRows(subject.schedules, unknown),
		hasSchedules = subject.schedules.isNotEmpty(),
	)

internal fun gradeScheduleStableKeys(schedules: List<GradeSchedule>): List<String> =
	uniqueStableKeys("grade", schedules.map(::gradeScheduleIdentity))

internal data class GradeScheduleRow(
	val stableKey: String,
	val type: String,
	val markMax: String,
)

internal fun gradeScheduleRows(schedules: List<GradeSchedule>, unknown: String): List<GradeScheduleRow> {
	val keys = gradeScheduleStableKeys(schedules)
	return schedules.mapIndexed { index, schedule ->
		GradeScheduleRow(
			stableKey = keys[index],
			type = schedule.type ?: unknown,
			markMax = schedule.markMax?.toString() ?: "-",
		)
	}
}

private fun scheduleLessonIdentity(lesson: ScheduleLesson): String =
	lesson.uuid?.takeIf(String::isNotBlank)
		?: listOf(lesson.timeslot, lesson.label, lesson.type, lesson.cabinet, lesson.teacher)
			.joinToString("|") { it.orEmpty() }

private fun gradeSubjectIdentity(subject: GradeSubject): String =
	subject.subjectName?.takeIf(String::isNotBlank)
		?: subject.schedules.joinToString(";") { schedule ->
			schedule.uuid?.takeIf(String::isNotBlank)
				?: listOf(schedule.date, schedule.timeStart, schedule.type).joinToString("|") { it.orEmpty() }
		}

private fun gradeScheduleIdentity(schedule: GradeSchedule): String =
	schedule.uuid?.takeIf(String::isNotBlank)
		?: listOf(schedule.date, schedule.timeStart, schedule.type, schedule.markMax?.toString())
			.joinToString("|") { it.orEmpty() }

private fun uniqueStableKeys(kind: String, identities: List<String>): List<String> {
	val occurrences = HashMap<String, Int>(identities.size)
	return identities.map { identity ->
		val occurrence = occurrences.getOrDefault(identity, 0)
		occurrences[identity] = occurrence + 1
		"$kind:${identity.length}:$identity:$occurrence"
	}
}
