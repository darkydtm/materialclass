package org.materialclass.data

import java.time.Instant
import org.materialclass.diagnostics.DiaryDiagnostics
import org.materialclass.diagnostics.DiaryOutcome
import org.materialclass.diagnostics.DiaryStage
import org.materialclass.api.AppError
import org.materialclass.api.GatewayReadResult
import org.materialclass.api.ReadContext

interface SchoolRepository {
	fun observeHome(): RepositoryObservation<HomeModel>
	fun observeDiary(range: DateRange): RepositoryObservation<DiaryModel>
	fun observeSchedule(range: DateRange): RepositoryObservation<ScheduleModel>
	fun observeGrades(period: String): RepositoryObservation<GradesModel>
	fun observeHomeworks(): RepositoryObservation<HomeworksModel>
	fun observeJournal(range: DateRange): RepositoryObservation<JournalGradesModel>
	fun observeProfile(): RepositoryObservation<ProfileModel>
	fun loadHome() { refreshHome() }
	fun loadDiary(range: DateRange) { refreshDiary(range) }
	fun loadSchedule(range: DateRange) { refreshSchedule(range) }
	fun loadGrades(period: String) { refreshGrades(period) }
	fun loadHomeworks() { refreshHomeworks() }
	fun loadJournal(range: DateRange) { refreshJournal(range) }
	fun loadProfile() { refreshProfile() }
	fun gradeComparison(uuid: String, type: String): GatewayReadResult<GradeComparison> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	fun diaryPeriods(): GatewayReadResult<PeriodsModel> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	fun refreshHome()
	fun refreshDiary(range: DateRange)
	fun refreshSchedule(range: DateRange)
	fun refreshGrades(period: String)
	fun refreshHomeworks()
	fun refreshJournal(range: DateRange)
	fun refreshProfile()
	fun logout()
}

interface RepositoryGateway {
	fun home(context: ReadContext): GatewayReadResult<HomeModel>
	fun diary(context: ReadContext): GatewayReadResult<DiaryModel>
	fun schedule(context: ReadContext): GatewayReadResult<ScheduleModel>
	fun grades(context: ReadContext): GatewayReadResult<GradesModel>
	fun homeworks(context: ReadContext): GatewayReadResult<HomeworksModel> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	fun journalGrades(context: ReadContext): GatewayReadResult<JournalGradesModel> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	fun gradeComparison(context: ReadContext, uuid: String, type: String): GatewayReadResult<GradeComparison> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	fun periods(context: ReadContext): GatewayReadResult<PeriodsModel> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	fun profile(): GatewayReadResult<ProfileModel>
	fun logout(): GatewayReadResult<Unit> = GatewayReadResult.Success(Unit)
	fun refreshSession(session: ActiveSession): Boolean = false
	fun refreshSession(session: ActiveSession, rejectedToken: String): Boolean = refreshSession(session)
}

interface SessionAccess {
	fun currentSession(): ActiveSession?
	fun tokenFor(session: ActiveSession): String?
	fun <T> withSessionLock(block: () -> T): T
}

interface SnapshotStore {
	fun read(session: ActiveSession): SnapshotStoreRead
	fun write(session: ActiveSession, slices: Map<String, CachedSlice>): Boolean
}

sealed interface SnapshotStoreRead {
	data class Hit(val slices: Map<String, CachedSlice>) : SnapshotStoreRead
	data object Missing : SnapshotStoreRead
	data object Unavailable : SnapshotStoreRead
}

data class CachedSlice(val payload: ByteArray, val capturedAt: Instant) {
	override fun equals(other: Any?): Boolean = other is CachedSlice && payload.contentEquals(other.payload) && capturedAt == other.capturedAt
	override fun hashCode(): Int = 31 * payload.contentHashCode() + capturedAt.hashCode()
}

class RepositoryObservation<T>(initial: DataState<T>) {
	@Volatile var current: DataState<T> = initial
		private set
	private val listeners = mutableListOf<(DataState<T>) -> Unit>()
	fun observe(listener: (DataState<T>) -> Unit) { synchronized(listeners) { listeners += listener }; listener(current) }
	internal fun update(state: DataState<T>) { current = state; synchronized(listeners) { listeners.toList() }.forEach { it(state) } }
}

sealed interface RepositoryEvent {
	data class Toast(val error: AppError) : RepositoryEvent
	data class RetryAvailable(val slice: String) : RepositoryEvent
}

class RepositoryEvents {
	private val listeners = mutableListOf<(RepositoryEvent) -> Unit>()
	fun observe(listener: (RepositoryEvent) -> Unit) { synchronized(listeners) { listeners += listener } }
	fun emit(event: RepositoryEvent) { synchronized(listeners) { listeners.toList() }.forEach { it(event) } }
}

class SchoolRepositoryImpl(
	private val gateway: RepositoryGateway,
	private val sessions: SessionAccess,
	private val store: SnapshotStore,
	private val now: () -> Instant = { Instant.now() },
	private val context: (String, String) -> ReadContext = { token, _ -> ReadContext(token) },
) : SchoolRepository {
	private val lock = Any()
	private val states = mutableMapOf<String, DataState<*>>()
	private val emptyOwners = mutableMapOf<String, ActiveSession>()
	private val observations = mutableMapOf<String, RepositoryObservation<*>>()
	private val revisions = mutableMapOf<String, Long>()
	private val requestedSlices = mutableSetOf<Pair<ActiveSession, String>>()
	private data class SimulatedChange(val session: ActiveSession, val scheduleKey: String, val lessonId: String, val homework: String?, val label: String, val gradePeriod: String?)
	private val simulatedChanges = mutableListOf<SimulatedChange>()
	private val events = RepositoryEvents()

	fun simulateSchoolEvent(homework: String?, label: String = "Test event", gradePeriod: String? = null): String? = sessions.withSessionLock {
		val session = sessions.currentSession() ?: return@withSessionLock null
		synchronized(lock) {
			val today = java.time.LocalDate.now()
			val monday = today.minusDays((today.dayOfWeek.value - 1).toLong()).plusWeeks(if (today.dayOfWeek.value >= 6) 1 else 0)
			val scheduleKey = observations.keys.lastOrNull { it.startsWith("schedule:") }
				?: states.keys.lastOrNull { it.startsWith("schedule:") }
				?: scheduleKey(DateRange(monday, monday.plusDays(6)))
			simulatedChanges.removeAll { it.session != session }
			val id = java.util.UUID.randomUUID().toString()
			simulatedChanges += SimulatedChange(session, scheduleKey, id, homework, label, gradePeriod)
			fun initialize(key: String, value: Any) {
				if (snapshotFor(states[key], session) == null) states[key] = DataState.Ready(Snapshot(session.accountId, session.generation, value, now()))
			}
			initialize(scheduleKey, ScheduleModel(0))
			if (homework != null) initialize(HOMEWORKS, HomeworksModel(emptyList()))
			else {
				initialize("journal:${scheduleKey.removePrefix("schedule:")}", JournalGradesModel(emptyList(), 0, 0))
				if (gradePeriod != null) initialize(gradesKey(gradePeriod), GradesModel(0))
			}
			states.toMap().forEach { (key, state) ->
				val snapshot = snapshotFor(state, session) ?: return@forEach
				val value = simulatedValue(key, session, snapshot.value) ?: return@forEach
				if (value != snapshot.value) {
					val next = DataState.Ready(Snapshot(session.accountId, session.generation, value, snapshot.capturedAt))
					states[key] = next
					update(key, next)
				}
			}
			id
		}
	}

	private fun simulatedValue(key: String, session: ActiveSession, original: Any?): Any? {
		var value = original
		for (change in simulatedChanges.filter { it.session == session }) {
			val range = change.scheduleKey.removePrefix("schedule:")
			value = when {
				change.homework != null && key == HOMEWORKS && value is HomeworksModel -> value.copy(items = value.items.filterNot { it.uuid == change.lessonId } + HomeworkItem(change.lessonId, change.label, null, change.homework, null, false))
				key == change.scheduleKey && value is ScheduleModel -> {
					val lesson = ScheduleLesson(change.lessonId, change.label, null, null, null, null, null, change.homework)
					val days = value.days.ifEmpty { listOf(ScheduleDay(range.substringBefore(':'), true, false, emptyList())) }
					val first = days.first()
					val updated = listOf(first.copy(lessons = first.lessons.filterNot { it.uuid == change.lessonId } + lesson)) + days.drop(1)
					value.copy(dayCount = updated.size, daysWithSchedule = updated.count { it.lessons.isNotEmpty() }, days = updated)
				}
				change.homework == null && key == "journal:$range" && value is JournalGradesModel -> value.copy(grades = value.grades.filterNot { it.scheduleUuid == change.lessonId } + JournalGrade(change.lessonId, null, null, null, null, null, "5"))
				change.homework == null && change.gradePeriod != null && key == gradesKey(change.gradePeriod) && value is GradesModel -> {
					val subjects = value.subjects.filterNot { subject -> subject.schedules.any { it.uuid == change.lessonId } } +
						GradeSubject("${change.label} ${change.lessonId.take(8)}", null, listOf(GradeSchedule(change.lessonId, null, null, 5, null, score = "5")))
					value.copy(subjectCount = subjects.size, subjects = subjects)
				}
				else -> value
			}
		}
		return value
	}
	fun events(): RepositoryEvents = events
	override fun observeHome() = observation<HomeModel>(HOME)
	override fun observeDiary(range: DateRange) = observation<DiaryModel>(diaryKey(range))
	override fun observeSchedule(range: DateRange) = observation<ScheduleModel>(scheduleKey(range))
	override fun observeGrades(period: String) = observation<GradesModel>(gradesKey(period))
	override fun observeHomeworks() = observation<HomeworksModel>(HOMEWORKS)
	override fun observeJournal(range: DateRange) = observation<JournalGradesModel>(journalKey(range))
	override fun observeProfile() = observation<ProfileModel>(PROFILE)
	override fun gradeComparison(uuid: String, type: String): GatewayReadResult<GradeComparison> =
		authenticatedRead("comparison") { gateway.gradeComparison(it, uuid, type) }

	override fun diaryPeriods(): GatewayReadResult<PeriodsModel> = authenticatedRead("periods") { gateway.periods(it) }

	private fun <T> authenticatedRead(key: String, call: (ReadContext) -> GatewayReadResult<T>): GatewayReadResult<T> {
		val session = sessions.currentSession() ?: return GatewayReadResult.Failure(AppError.LoginRequired)
		var token = sessions.tokenFor(session)
		if (token == null && gateway.refreshSession(session)) token = sessions.tokenFor(session)
		if (token == null || sessions.currentSession() != session) return GatewayReadResult.Failure(AppError.LoginRequired)
		var result = call(context(token, key))
		if (result is GatewayReadResult.Failure && result.error == AppError.Unauthorized && sessions.currentSession() == session && gateway.refreshSession(session, token)) {
			val renewed = sessions.tokenFor(session)
			if (renewed != null && sessions.currentSession() == session) result = call(context(renewed, key))
		}
		return sessions.withSessionLock { if (sessions.currentSession() == session) result else GatewayReadResult.Failure(AppError.LoginRequired) }
	}

	override fun refreshHome() { refresh(HOME) { gateway.home(it) } }
	override fun refreshDiary(range: DateRange) { refresh(diaryKey(range)) { gateway.diary(it) } }
	override fun refreshSchedule(range: DateRange) { refresh(scheduleKey(range)) { gateway.schedule(it) } }
	fun refreshScheduleFor(session: ActiveSession, range: DateRange) = refresh(scheduleKey(range), session) { gateway.schedule(it) }
	override fun refreshGrades(period: String) {
		refresh(gradesKey(period)) { gateway.grades(it) }
	}
	fun refreshGradesFor(session: ActiveSession, period: String) = refresh(gradesKey(period), session) { gateway.grades(it) }
	override fun refreshHomeworks() { refresh(HOMEWORKS) { gateway.homeworks(it) } }
	override fun refreshJournal(range: DateRange) { refresh(journalKey(range)) { gateway.journalGrades(it) } }
	override fun refreshProfile() { refresh(PROFILE) { gateway.profile() } }
	override fun loadHome() { load(HOME) { gateway.home(it) } }
	override fun loadDiary(range: DateRange) { load(diaryKey(range)) { gateway.diary(it) } }
	override fun loadSchedule(range: DateRange) { load(scheduleKey(range)) { gateway.schedule(it) } }
	override fun loadGrades(period: String) { load(gradesKey(period)) { gateway.grades(it) } }
	override fun loadHomeworks() { load(HOMEWORKS) { gateway.homeworks(it) } }
	override fun loadJournal(range: DateRange) { load(journalKey(range)) { gateway.journalGrades(it) } }
	override fun loadProfile() { load(PROFILE) { gateway.profile() } }
	override fun logout() {
		if (gateway.logout() !is GatewayReadResult.Success) return
		sessions.withSessionLock { synchronized(lock) { states.clear(); requestedSlices.clear(); observations.values.forEach { it.update(DataState.Loading) } } }
	}

	private fun <T> load(key: String, call: (ReadContext) -> GatewayReadResult<T>) {
		val session = sessions.currentSession() ?: run { refresh(key, call = call); return }
		val existing = synchronized(lock) { states[key]?.takeIf { snapshotFor(it, session) != null } }
		val needsCache = existing == null && synchronized(lock) { (session to key) !in requestedSlices }
		val restored = if (needsCache) readSlice<T>(key, session) else null
		val shouldLoad = sessions.withSessionLock {
			if (sessions.currentSession() != session) return@withSessionLock false
			synchronized(lock) {
				if ((session to key) in requestedSlices) return@synchronized false
				val state = states[key]?.takeIf { snapshotFor(it, session) != null || (it is DataState.Empty && emptyOwners[key] == session) } ?: restored?.also {
					states[key] = it
					if (it is DataState.Empty) emptyOwners[key] = session
					update(key, it)
				}
				if (state != null && snapshotFor(state, session) == null && state !is DataState.Empty) {
					states.remove(key)
					update(key, DataState.Loading)
				}
				requestedSlices.add(session to key)
			}
		}
		if (shouldLoad) refresh(key, session, call)
	}

	private fun snapshotFor(state: DataState<*>?, session: ActiveSession): Snapshot<*>? {
		val snapshot = when (state) {
			is DataState.Ready<*> -> state.snapshot
			is DataState.Stale<*> -> state.snapshot
			is DataState.Error<*> -> state.snapshot
			is DataState.Offline<*> -> state.snapshot
			else -> null
		}
		return snapshot?.takeIf { it.accountId == session.accountId && it.generation == session.generation }
	}

	@Suppress("UNCHECKED_CAST")
	private fun <T> observation(key: String): RepositoryObservation<T> = sessions.withSessionLock { synchronized(lock) {
		val session = sessions.currentSession()
		val state = states[key]
		val hasSnapshot = state is DataState.Ready<*> || state is DataState.Stale<*> || (state is DataState.Error<*> && state.snapshot != null) || (state is DataState.Offline<*> && state.snapshot != null)
		if ((state is DataState.Empty && emptyOwners[key] != session) || (hasSnapshot && (session == null || snapshotFor(state, session) == null))) {
			states.remove(key)
			emptyOwners.remove(key)
			update(key, DataState.Loading)
		}
		@Suppress("UNCHECKED_CAST")
		(observations[key] as RepositoryObservation<T>?)
			?: RepositoryObservation(states[key] as DataState<T>? ?: DataState.Loading).also {
				observations[key] = it
			}
	} }

	private fun <T> refresh(key: String, expectedSession: ActiveSession? = null, call: (ReadContext) -> GatewayReadResult<T>): Boolean {
		if (key.startsWith("grades:")) DiaryDiagnostics.record(DiaryStage.REPOSITORY, DiaryOutcome.START)
		val session = sessions.currentSession() ?: run {
			if (expectedSession == null) publishFailureIfCurrent(key, null, AppError.LoginRequired)
			return false
		}
		if (expectedSession != null && session != expectedSession) return false
		observation<Any>(key)
		val revision = synchronized(lock) { (revisions[key] ?: 0L).plus(1).also { revisions[key] = it } }
		val needsRestore = synchronized(lock) { states[key] == null || snapshotFor(states[key], session) == null }
		if (needsRestore) {
			val cached = readSlice<T>(key, session)
			if (cached != null) sessions.withSessionLock {
				if (sessions.currentSession() == session) synchronized(lock) {
					if (states[key] == null || snapshotFor(states[key], session) == null) {
						states[key] = cached
						if (cached is DataState.Empty) emptyOwners[key] = session
						update(key, cached)
					}
				}
			}
		}
		val token = sessions.tokenFor(session) ?: run {
			if (sessions.currentSession() == session) {
				val refreshed = gateway.refreshSession(session)
				if (sessions.currentSession() != session) return false
				if (refreshed) {
					val refreshedToken = sessions.tokenFor(session) ?: run {
						publishFailureIfCurrent(key, session, AppError.LoginRequired)
						return false
					}
					if (sessions.currentSession() != session) return false
					return refreshWithToken(key, session, revision, call, refreshedToken)
				}
				publishFailureIfCurrent(key, session, AppError.LoginRequired)
			}
			return false
		}
		return refreshWithToken(key, session, revision, call, token)
	}

	private fun <T> refreshWithToken(
		key: String,
		session: ActiveSession,
		revision: Long,
		call: (ReadContext) -> GatewayReadResult<T>,
		token: String,
	): Boolean {
		var result = try { call(context(token, key)) } catch (exception: InterruptedException) {
			Thread.currentThread().interrupt()
			throw exception
		} catch (exception: java.util.concurrent.CancellationException) {
			throw exception
		} catch (exception: Exception) {
			if (key.startsWith("grades:")) DiaryDiagnostics.record(DiaryStage.REPOSITORY, DiaryOutcome.FAILURE, error = AppError.Network, exception = exception)
			GatewayReadResult.Failure(AppError.Network)
		}
		if (result is GatewayReadResult.Failure && result.error == AppError.Unauthorized && sessions.currentSession() == session) {
			val refreshed = gateway.refreshSession(session, token)
			if (refreshed && sessions.currentSession() == session) {
				val refreshedToken = sessions.tokenFor(session)
				if (refreshedToken != null) {
					val retriedResult = try { call(context(refreshedToken, key)) } catch (exception: InterruptedException) {
						Thread.currentThread().interrupt()
						throw exception
					} catch (exception: java.util.concurrent.CancellationException) {
						throw exception
					} catch (exception: Exception) {
						GatewayReadResult.Failure(AppError.Network)
					}
					result = if (sessions.currentSession() == session) retriedResult else GatewayReadResult.Failure(AppError.LoginRequired)
				}
			}
		}
		if (sessions.currentSession() != session || Thread.currentThread().isInterrupted) return false
		return sessions.withSessionLock {
			if (sessions.currentSession() != session) false
			else synchronized(lock) {
				if (revisions[key] != revision) false else handleResult(key, session, result)
			}
		}
	}

	private fun publishFailureIfCurrent(key: String, session: ActiveSession?, error: AppError) = sessions.withSessionLock {
		if (sessions.currentSession() == session) synchronized(lock) { handleFailure(key, error) }
	}
	private fun <T> handleResult(key: String, session: ActiveSession, result: GatewayReadResult<T>): Boolean = when (result) {
		is GatewayReadResult.Success -> commit(key, session, result.value)
		GatewayReadResult.Empty -> {
			writeSlices(session, key, CachedSlice(EMPTY_PAYLOAD, now()))
			val emptyValue: Any? = when {
				key == HOMEWORKS -> HomeworksModel(emptyList())
				key.startsWith("journal:") -> JournalGradesModel(emptyList(), 0, 0)
				key.startsWith("schedule:") -> ScheduleModel(0)
				key.startsWith("grades:") -> GradesModel(0)
				else -> null
			}
			val visible = simulatedValue(key, session, emptyValue)
			if (visible != emptyValue && visible != null) {
				val state = DataState.Ready(Snapshot(session.accountId, session.generation, visible, now()))
				states[key] = state
				update(key, state)
			} else {
				states[key] = DataState.Empty
				emptyOwners[key] = session
				update(key, DataState.Empty)
			}
			true
		}
		is GatewayReadResult.Failure -> { handleFailure(key, result.error); false }
	}

	private fun handleFailure(key: String, error: AppError) {
		if (key.startsWith("grades:")) DiaryDiagnostics.record(DiaryStage.REPOSITORY, DiaryOutcome.FAILURE, error = error)
		val previous = states[key]
		if (previous is DataState.Empty) {
			emitFailure(key, error)
			return
		}
		val snapshot = when (previous) {
			is DataState.Ready<*> -> previous.snapshot
			is DataState.Stale<*> -> previous.snapshot
			is DataState.Error<*> -> previous.snapshot
			else -> null
		}
		val next = if (snapshot != null) {
			DataState.Error(error, snapshot)
		} else if (error == AppError.Offline) {
			DataState.Offline<Any>()
		} else {
			DataState.Error(error)
		}
		states[key] = next
		@Suppress("UNCHECKED_CAST")
		update(key, next as DataState<Any>)
		emitFailure(key, error)
	}

	private fun <T> commit(key: String, session: ActiveSession, value: T): Boolean {
		val snapshot = Snapshot(session.accountId, session.generation, value, now())
		val payload = runCatching {
			java.io.ByteArrayOutputStream().also { output -> java.io.ObjectOutputStream(output).use { it.writeObject(value) } }.toByteArray()
		}.onSuccess {
			if (key.startsWith("grades:")) DiaryDiagnostics.record(DiaryStage.SERIALIZE, DiaryOutcome.SUCCESS)
		}.onFailure { exception ->
			if (key.startsWith("grades:")) DiaryDiagnostics.record(DiaryStage.SERIALIZE, DiaryOutcome.FAILURE, exception = exception)
		}.getOrNull()
		if (payload != null) writeSlices(session, key, CachedSlice(payload, snapshot.capturedAt))
		@Suppress("UNCHECKED_CAST")
		val visible = simulatedValue(key, session, value) as T
		val visibleSnapshot = snapshot.copy(value = visible)
		states[key] = DataState.Ready(visibleSnapshot)
		update(key, DataState.Ready(visibleSnapshot))
		return true
	}

	@Suppress("UNCHECKED_CAST")
	private fun <T> restoreSlice(key: String, session: ActiveSession) {
		readSlice<T>(key, session)?.let { states[key] = it; update(key, it) }
	}

	@Suppress("UNCHECKED_CAST")
	private fun <T> readSlice(key: String, session: ActiveSession): DataState<T>? {
		val slice = (store.read(session) as? SnapshotStoreRead.Hit)?.slices?.get(key) ?: return null
		if (slice.payload.contentEquals(EMPTY_PAYLOAD)) return DataState.Empty
		val value = runCatching {
			java.io.ObjectInputStream(slice.payload.inputStream()).use { input ->
				val decoded = input.readObject()
				val valid = when {
					key == HOME -> decoded is HomeModel
					key == PROFILE -> decoded is ProfileModel
					key == HOMEWORKS -> decoded is HomeworksModel
					key.startsWith("diary:") -> decoded is DiaryModel
					key.startsWith("schedule:") -> decoded is ScheduleModel
					key.startsWith("grades:") -> decoded is GradesModel
					key.startsWith("journal:") -> decoded is JournalGradesModel
					else -> false
				}
				if (valid) decoded as T else null
			}
		}.getOrNull() ?: return null
		return DataState.Stale(Snapshot(session.accountId, session.generation, value, slice.capturedAt))
	}

	private fun writeSlices(session: ActiveSession, key: String, slice: CachedSlice): Boolean {
		val existing = when (val result = runCatching { store.read(session) }.getOrDefault(SnapshotStoreRead.Unavailable)) {
			is SnapshotStoreRead.Hit -> result.slices
			SnapshotStoreRead.Missing -> emptyMap()
			SnapshotStoreRead.Unavailable -> return false
		}
		val retained = (existing + (key to slice)).toMutableMap()
		while (retained.size > 64 || retained.values.sumOf { it.payload.size.toLong() } > 16 * 1024 * 1024) {
			val oldest = retained.filterKeys { it != key }.minWithOrNull(compareBy({ it.value.capturedAt }, { it.key })) ?: return false
			retained.remove(oldest.key)
		}
		val saved = runCatching { store.write(session, retained) }.getOrDefault(false)
		if (key.startsWith("grades:")) DiaryDiagnostics.record(DiaryStage.SNAPSHOT, if (saved) DiaryOutcome.SUCCESS else DiaryOutcome.FAILURE)
		return saved
	}

	private fun emitFailure(key: String, error: AppError) {
		events.emit(RepositoryEvent.Toast(error))
		events.emit(RepositoryEvent.RetryAvailable(key))
	}

	@Suppress("UNCHECKED_CAST")
	private fun <T> update(key: String, state: DataState<T>) {
		(observations[key] as RepositoryObservation<T>?)?.update(state)
	}
	private fun diaryKey(range: DateRange) = "diary:${range.start}:${range.endInclusive}"
	private fun scheduleKey(range: DateRange) = "schedule:${range.start}:${range.endInclusive}"
	private fun gradesKey(period: String) = "grades:$period"
	private fun journalKey(range: DateRange) = "journal:${range.start}:${range.endInclusive}"
	private companion object { const val HOME = "home"; const val PROFILE = "profile"; const val HOMEWORKS = "homeworks"; val EMPTY_PAYLOAD = byteArrayOf(0) }
}
