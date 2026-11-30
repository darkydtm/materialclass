package org.materialclass.data

import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.materialclass.api.AppError
import org.materialclass.api.GatewayReadResult
import org.materialclass.api.ReadContext
import org.materialclass.diagnostics.DiaryDiagnostics

class SchoolRepositoryTest {
	private val account = AccountId("synthetic-account")
	private val range = DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 7))
	private val session = ActiveSession(account, Generation(1))
	private val capturedAt = Instant.parse("2026-01-02T03:04:05Z")

	@Test
	fun simulatedEventsUpdateObservationsWithoutChangingCachedData() {
		val fixture = Fixture()
		val lesson = ScheduleLesson("lesson", "Subject", null, null, null, null, null, null)
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(1, 1, listOf(ScheduleDay("2026-01-02", true, false, listOf(lesson)))))
		fixture.repository.refreshSchedule(range)
		val journal = fixture.repository.observeJournal(range)
		val gradeId = fixture.repository.simulateSchoolEvent(null)!!
		assertEquals("5", (journal.current as DataState.Ready).snapshot.value.grades.single().mark)
		val homeworkId = fixture.repository.simulateSchoolEvent("Test homework")!!
		val schedule = (fixture.repository.observeSchedule(range).current as DataState.Ready).snapshot.value
		assertEquals(lesson, schedule.days.single().lessons.first())
		assertTrue(schedule.days.single().lessons.any { it.uuid == gradeId })
		assertEquals("Test homework", schedule.days.single().lessons.single { it.uuid == homeworkId }.homework)
		fixture.repository.refreshSchedule(range)
		assertEquals("Test homework", (fixture.repository.observeSchedule(range).current as DataState.Ready).snapshot.value.days.single().lessons.single { it.uuid == homeworkId }.homework)
		val recreated = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })
		fixture.gateway.scheduleResult = GatewayReadResult.Failure(AppError.Offline)
		recreated.loadSchedule(range)
		assertEquals(null, (recreated.observeSchedule(range).current as DataState.Error).snapshot!!.value.days.single().lessons.single().homework)
	}

	@Test
	fun simulatedGradesPreserveExistingGradesAndAreNotCached() {
		val fixture = Fixture()
		val lesson = ScheduleLesson("real", "Subject", null, null, null, null, null, null)
		val realGrade = JournalGrade("real", null, null, null, null, null, "3")
		val subject = GradeSubject("Subject", null, listOf(GradeSchedule("real", null, null, 5, null, score = "3")))
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(1, 1, listOf(ScheduleDay("2026-01-02", true, false, listOf(lesson)))))
		fixture.gateway.journalResult = GatewayReadResult.Success(JournalGradesModel(listOf(realGrade), 1, 0))
		fixture.gateway.gradesResult = GatewayReadResult.Success(GradesModel(1, listOf(subject)))
		fixture.repository.refreshSchedule(range)
		val schedule = fixture.repository.observeSchedule(range)
		fixture.repository.refreshJournal(range)
		fixture.repository.refreshGrades("1")
		val first = fixture.repository.simulateSchoolEvent(null, "Test event", "1")!!
		val second = fixture.repository.simulateSchoolEvent(null, "Test event", "1")!!
		assertTrue(first != second && first != "real" && second != "real")
		val journal = (fixture.repository.observeJournal(range).current as DataState.Ready).snapshot.value
		assertEquals(realGrade, journal.grades.single { it.scheduleUuid == "real" })
		assertEquals(setOf(first, second), journal.grades.filter { it.scheduleUuid != "real" }.map { it.scheduleUuid }.toSet())
		val grades = (fixture.repository.observeGrades("1").current as DataState.Ready).snapshot.value
		assertEquals(subject, grades.subjects.first())
		assertEquals(setOf(first, second), grades.subjects.drop(1).flatMap { it.schedules }.map { it.uuid }.toSet())
		assertEquals(lesson, (schedule.current as DataState.Ready).snapshot.value.days.single().lessons.first())
		fixture.repository.refreshJournal(range)
		fixture.repository.refreshGrades("1")
		assertEquals(setOf("real", first, second), (fixture.repository.observeJournal(range).current as DataState.Ready).snapshot.value.grades.map { it.scheduleUuid }.toSet())
		assertEquals(3, (fixture.repository.observeGrades("1").current as DataState.Ready).snapshot.value.subjects.size)
		val recreated = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })
		fixture.gateway.journalResult = GatewayReadResult.Failure(AppError.Offline)
		fixture.gateway.gradesResult = GatewayReadResult.Failure(AppError.Offline)
		recreated.loadJournal(range)
		recreated.loadGrades("1")
		assertEquals(listOf(realGrade), (recreated.observeJournal(range).current as DataState.Error).snapshot!!.value.grades)
		assertEquals(listOf(subject), (recreated.observeGrades("1").current as DataState.Error).snapshot!!.value.subjects)
	}

	@Test
	fun simulationWorksWithEmptyScheduleButRequiresSession() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Empty
		fixture.repository.refreshSchedule(range)
		val schedule = fixture.repository.observeSchedule(range)
		val id = fixture.repository.simulateSchoolEvent(null)!!
		assertEquals(id, (schedule.current as DataState.Ready).snapshot.value.days.single().lessons.single().uuid)
		fixture.repository.refreshSchedule(range)
		assertEquals(id, (schedule.current as DataState.Ready).snapshot.value.days.single().lessons.single().uuid)
		fixture.sessions.active = null
		assertEquals(null, fixture.repository.simulateSchoolEvent("Test"))
	}

	@Test
	fun loadAfterRepositoryRecreationRestoresCachedSchedule() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(5, 1))
		fixture.repository.refreshSchedule(range)
		val count = fixture.gateway.scheduleCalls
		val recreated = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })

		val states = mutableListOf<DataState<ScheduleModel>>()
		recreated.observeSchedule(range).observe { states.add(it) }
		recreated.loadSchedule(range)

		assertTrue(states.any { it is DataState.Stale })
		assertTrue(states.last() is DataState.Ready)
		assertEquals(count + 1, fixture.gateway.scheduleCalls)
	}

	@Test
	fun refreshKeepsCachedGradesUntilFailureAndIsolatesPeriods() {
		val fixture = Fixture()
		fixture.gateway.gradesResult = GatewayReadResult.Success(GradesModel(2))
		fixture.repository.refreshGrades("1")
		val states = mutableListOf<DataState<GradesModel>>()
		fixture.repository.observeGrades("1").observe { states.add(it) }
		fixture.gateway.gradesResult = GatewayReadResult.Failure(AppError.Offline)
		fixture.repository.refreshGrades("1")
		assertFalse(states.any { it is DataState.Loading })
		assertEquals(2, (states.last() as DataState.Error).snapshot!!.value.subjectCount)
		assertEquals(DataState.Loading, fixture.repository.observeGrades("2").current)
		assertTrue(fixture.events.any { it == RepositoryEvent.Toast(AppError.Offline) })
	}

	@Test
	fun cachedEmptySurvivesFailedRefresh() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Empty
		fixture.repository.refreshSchedule(range)
		fixture.gateway.scheduleResult = GatewayReadResult.Failure(AppError.Offline)
		val restarted = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })
		restarted.loadSchedule(range)
		assertTrue(restarted.observeSchedule(range).current is DataState.Empty)
	}

	@Test
	fun emptyStateIsNotReusedForAnotherSession() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Empty
		fixture.repository.refreshSchedule(range)
		fixture.sessions.active = ActiveSession(AccountId("other-account"), Generation(2))
		fixture.gateway.scheduleResult = GatewayReadResult.Failure(AppError.Offline)
		fixture.repository.refreshSchedule(range)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Offline)
	}

	@Test
	fun unavailableSnapshotIsNotOverwrittenAndNetworkResultIsPublished() {
		val fixture = Fixture()
		var writes = 0
		val store = object : SnapshotStore {
			override fun read(session: ActiveSession) = SnapshotStoreRead.Unavailable
			override fun write(session: ActiveSession, slices: Map<String, CachedSlice>): Boolean { writes++; return true }
		}
		val repository = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, store, { capturedAt })
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))
		repository.refreshSchedule(range)
		assertEquals(0, writes)
		assertTrue(repository.observeSchedule(range).current is DataState.Ready)
	}

	@Test
	fun newSliceEvictsOldestWhenCacheIsFull() {
		val fixture = Fixture()
		val slices = (0 until 64).associate { "old:$it" to CachedSlice(byteArrayOf(1), capturedAt.minusSeconds((64 - it).toLong())) }
		fixture.store.write(session, slices)
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))
		fixture.repository.refreshSchedule(range)
		val saved = (fixture.store.read(session) as SnapshotStoreRead.Hit).slices
		assertEquals(64, saved.size)
		assertFalse(saved.containsKey("old:0"))
		assertTrue(saved.keys.any { it.startsWith("schedule:") })
	}

	@Test
	fun loadDoesNotPublishCacheAfterLogoutDuringDiskRead() {
		val sessionLock = java.util.concurrent.locks.ReentrantLock()
		val started = CountDownLatch(1)
		val finishRead = CountDownLatch(1)
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(5, 1))
		fixture.repository.refreshSchedule(range)
		val recreatedStore = fixture.store
		val blockingStore = object : SnapshotStore {
			override fun read(session: ActiveSession): SnapshotStoreRead {
				started.countDown()
				check(finishRead.await(5, TimeUnit.SECONDS))
				return fixture.store.read(session)
			}
			override fun write(session: ActiveSession, slices: Map<String, CachedSlice>) = fixture.store.write(session, slices)
		}
		val access = LockedFakeSessionAccess(fixture.sessions, sessionLock)
		val repository = SchoolRepositoryImpl(fixture.gateway, access, blockingStore, { capturedAt })
		val observation = repository.observeSchedule(range)
		val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
		try {
			val load = pool.submit { repository.loadSchedule(range) }
			assertTrue(started.await(5, TimeUnit.SECONDS))
			val logout = pool.submit { sessionLock.lock(); try { fixture.sessions.active = null } finally { sessionLock.unlock() } }
			logout.get(5, TimeUnit.SECONDS)
			finishRead.countDown()
			load.get(5, TimeUnit.SECONDS)
			assertFalse(observation.current is DataState.Stale)
		} finally { finishRead.countDown(); pool.shutdownNow() }
	}

	@Test
	fun refreshCacheRestoreDoesNotPublishAfterAccountReplacementDuringDiskRead() {
		val sessionLock = java.util.concurrent.locks.ReentrantLock()
		val started = CountDownLatch(1)
		val finishRead = CountDownLatch(1)
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(5, 1))
		fixture.repository.refreshSchedule(range)
		val recreatedStore = fixture.store
		val blockingStore = object : SnapshotStore {
			override fun read(session: ActiveSession): SnapshotStoreRead {
				started.countDown()
				check(finishRead.await(5, TimeUnit.SECONDS))
				return fixture.store.read(session)
			}
			override fun write(session: ActiveSession, slices: Map<String, CachedSlice>) = fixture.store.write(session, slices)
		}
		val access = LockedFakeSessionAccess(fixture.sessions, sessionLock)
		val repository = SchoolRepositoryImpl(fixture.gateway, access, blockingStore, { capturedAt })
		val observation = repository.observeSchedule(range)
		val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
		try {
			val refresh = pool.submit { repository.refreshSchedule(range) }
			assertTrue(started.await(5, TimeUnit.SECONDS))
			val replacement = pool.submit { sessionLock.lock(); try { fixture.sessions.active = ActiveSession(AccountId("replacement"), Generation(2)) } finally { sessionLock.unlock() } }
			replacement.get(5, TimeUnit.SECONDS)
			finishRead.countDown()
			refresh.get(5, TimeUnit.SECONDS)
			assertFalse(observation.current is DataState.Stale)
		} finally { finishRead.countDown(); pool.shutdownNow() }
	}

	@Test
	fun expiredSessionRefreshesThenRetriesTheUserRead() {
		val fixture = Fixture()
		fixture.sessions.expired = true
		fixture.gateway.refreshResult = true
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))

		fixture.repository.refreshSchedule(range)

		assertEquals(1, fixture.gateway.refreshCalls)
		assertEquals(1, fixture.gateway.scheduleCalls)
		assertEquals("refreshed-token", fixture.sessions.lastToken)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Ready)
	}

	@Test
	fun expiredSessionWithoutRefreshTokenFailsReadWithoutRetryingIt() {
		val fixture = Fixture()
		fixture.sessions.expired = true
		fixture.gateway.refreshResult = false

		fixture.repository.refreshSchedule(range)

		assertEquals(1, fixture.gateway.refreshCalls)
		assertEquals(0, fixture.gateway.scheduleCalls)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Error)
	}

	@Test
	fun tabLoadsFetchEachSliceOnlyOnceButExplicitRefreshFetchesAgain() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))

		fixture.repository.loadSchedule(range)
		fixture.repository.loadSchedule(range)
		fixture.repository.refreshSchedule(range)

		assertEquals(2, fixture.gateway.scheduleCalls)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Ready)
	}

	@Test
	fun failedInitialTabLoadIsNotRepeatedUntilExplicitRefresh() {
		val fixture = Fixture()
		fixture.repository.loadSchedule(range)
		fixture.repository.loadSchedule(range)

		assertEquals(1, fixture.gateway.scheduleCalls)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Offline)

		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))
		fixture.repository.refreshSchedule(range)

		assertEquals(2, fixture.gateway.scheduleCalls)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Ready)
	}

	@Test
	fun tabLoadUsesStoredSnapshotAndRefreshesOnce() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))
		fixture.repository.refreshSchedule(range)
		val restarted = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })

		restarted.loadSchedule(range)

		assertEquals(2, fixture.gateway.scheduleCalls)
		assertTrue(restarted.observeSchedule(range).current is DataState.Ready)
	}

	@Test
	fun tabLoadsAreScopedToAccountGeneration() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(3, 1))
		fixture.repository.loadSchedule(range)
		fixture.sessions.active = ActiveSession(AccountId("replacement"), Generation(2))

		fixture.repository.loadSchedule(range)

		assertEquals(2, fixture.gateway.scheduleCalls)
	}

	@Test
	fun concurrentTabLoadsShareOneNetworkRequest() {
		val fixture = Fixture()
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		fixture.gateway.scheduleCall = {
			started.countDown()
			check(release.await(5, TimeUnit.SECONDS))
			GatewayReadResult.Success(ScheduleModel(3, 1))
		}
		val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
		try {
			val first = executor.submit { fixture.repository.loadSchedule(range) }
			assertTrue(started.await(5, TimeUnit.SECONDS))
			fixture.repository.loadSchedule(range)
			release.countDown()
			first.get(5, TimeUnit.SECONDS)
			assertEquals(1, fixture.gateway.scheduleCalls)
		} finally {
			release.countDown()
			executor.shutdownNow()
		}
	}

	@Test
	fun unauthorizedReadRefreshesAndRetriesOnce() {
		val fixture = Fixture()
		fixture.gateway.refreshResult = true
		var calls = 0
		fixture.gateway.scheduleCall = {
			if (++calls == 1) GatewayReadResult.Failure(AppError.Unauthorized)
			else GatewayReadResult.Success(ScheduleModel(3, 1))
		}
		fixture.repository.refreshSchedule(range)
		assertEquals(1, fixture.gateway.refreshCalls)
		assertEquals(2, calls)
		assertTrue(fixture.repository.observeSchedule(range).current is DataState.Ready)
	}

	@Test
	fun expiredComparisonRefreshesBeforeRequest() {
		val fixture = Fixture()
		fixture.sessions.expired = true
		fixture.gateway.refreshResult = true
		fixture.repository.gradeComparison("synthetic", "synthetic")
		assertEquals(1, fixture.gateway.refreshCalls)
		assertEquals(1, fixture.gateway.comparisonCalls)
	}

	@Test
	fun replacementDuringExpiredRefreshCannotRetryOrPublish() {
		val fixture = Fixture()
		fixture.sessions.expired = true
		fixture.gateway.refreshResult = true
		fixture.gateway.onRefresh = { fixture.sessions.active = ActiveSession(AccountId("replacement"), Generation(2)) }
		fixture.repository.refreshSchedule(range)
		assertEquals(0, fixture.gateway.scheduleCalls)
		assertEquals(DataState.Loading, fixture.repository.observeSchedule(range).current)
	}

	@Test
	fun unauthorizedComparisonRefreshesAndRetriesOnce() {
		val fixture = Fixture()
		fixture.gateway.refreshResult = true
		fixture.gateway.comparisonCall = { if (fixture.gateway.comparisonCalls == 1) GatewayReadResult.Failure(AppError.Unauthorized) else GatewayReadResult.Empty }
		assertEquals(GatewayReadResult.Empty, fixture.repository.gradeComparison("synthetic", "synthetic"))
		assertEquals(1, fixture.gateway.refreshCalls)
		assertEquals(2, fixture.gateway.comparisonCalls)
	}

	@Test
	fun olderGradesResponseCannotOverwriteNewerPeriodRequest() {
		val fixture = Fixture()
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val calls = java.util.concurrent.atomic.AtomicInteger()
		fixture.gateway.gradesCall = {
			if (calls.incrementAndGet() == 1) {
				started.countDown()
				check(release.await(5, TimeUnit.SECONDS))
				GatewayReadResult.Success(GradesModel(1))
			} else GatewayReadResult.Success(GradesModel(2))
		}
		val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
		try {
			val old = executor.submit { fixture.repository.refreshGrades("2") }
			assertTrue(started.await(5, TimeUnit.SECONDS))
			fixture.repository.refreshGrades("2")
			release.countDown()
			old.get(5, TimeUnit.SECONDS)
			assertEquals(2, (fixture.repository.observeGrades("2").current as DataState.Ready).snapshot.value.subjectCount)
		} finally {
			release.countDown()
			executor.shutdownNow()
		}
	}

	@Test
	fun missingSessionFailureCannotOverwriteReplacementAccount() {
		val replacement = ActiveSession(AccountId("synthetic-replacement"), Generation(2))
		val sessions = object : SessionAccess {
			var active: ActiveSession? = null
			override fun currentSession(): ActiveSession? {
				val previous = active
				if (previous == null) active = replacement
				return previous
			}
			override fun tokenFor(session: ActiveSession): String? = "synthetic-token"
			override fun <T> withSessionLock(block: () -> T): T = synchronized(this) { block() }
		}
		val repository = SchoolRepositoryImpl(FakeGateway(), sessions, MemorySnapshotStore())
		val events = mutableListOf<RepositoryEvent>()
		repository.events().observe { events += it }

		repository.refreshSchedule(range)

		assertEquals(DataState.Loading, repository.observeSchedule(range).current)
		assertTrue(events.isEmpty())
	}

	@Test
	fun backgroundScheduleFailureReportsUnsuccessfulRefresh() {
		val fixture = Fixture()
		fixture.gateway.scheduleResult = GatewayReadResult.Failure(AppError.Offline)
		val method = fixture.repository.javaClass.getMethod("refreshScheduleFor", ActiveSession::class.java, DateRange::class.java)

		assertEquals(false, method.invoke(fixture.repository, session, range))
	}

	@Test
	fun backgroundGradesUseSelectedPeriodAndPreserveScheduleOnHttp426() {
		val fixture = Fixture()
		val keys = mutableListOf<String>()
		val repository = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt }, { token, key ->
			keys += key
			ReadContext(token)
		})
		fixture.gateway.gradesResult = GatewayReadResult.Success(GradesModel(1))
		repository.refreshGrades("3")
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(2, 1))
		assertTrue(repository.refreshScheduleFor(session, range))
		val saved = fixture.store.read(session)
		fixture.gateway.gradesResult = GatewayReadResult.Failure(AppError.HttpStatus(426))

		assertFalse(repository.refreshGradesFor(session, "3"))
		assertEquals("grades:3", keys.last())
		assertEquals(saved, fixture.store.read(session))
		assertEquals(AppError.HttpStatus(426), (repository.observeGrades("3").current as DataState.Error).error)
	}

	@Test
	fun backgroundGradesResponseAfterReplacementDoesNotWriteOrPublish() {
		val fixture = Fixture()
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
		fixture.gateway.gradesCall = {
			started.countDown()
			check(release.await(5, TimeUnit.SECONDS))
			GatewayReadResult.Success(GradesModel(9))
		}
		try {
			val call = executor.submit<Boolean> { fixture.repository.refreshGradesFor(session, "2") }
			assertTrue(started.await(5, TimeUnit.SECONDS))
			val replacement = ActiveSession(AccountId("replacement"), Generation(2))
			fixture.sessions.withSessionLock { fixture.sessions.active = replacement }
			release.countDown()
			assertFalse(call.get(5, TimeUnit.SECONDS))
			assertTrue((fixture.store.read(session) as SnapshotStoreRead.Hit).slices.isEmpty())
			assertTrue((fixture.store.read(replacement) as SnapshotStoreRead.Hit).slices.isEmpty())
			assertEquals(DataState.Loading, fixture.repository.observeGrades("2").current)
		} finally {
			release.countDown()
			executor.shutdownNow()
		}
	}

	@Test
	fun backgroundScheduleResponseAfterAccountReplacementIsDiscarded() {
		val fixture = Fixture()
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
		fixture.gateway.scheduleCall = {
			started.countDown()
			check(release.await(5, TimeUnit.SECONDS))
			GatewayReadResult.Success(ScheduleModel(9, 1))
		}
		try {
			val call = executor.submit { fixture.repository.refreshScheduleFor(session, range) }
			assertTrue(started.await(5, TimeUnit.SECONDS))
			val replacement = ActiveSession(AccountId("synthetic-other"), Generation(2))
			fixture.sessions.withSessionLock { fixture.sessions.active = replacement }
			release.countDown()
			call.get(5, TimeUnit.SECONDS)
			assertEquals(emptyMap<String, CachedSlice>(), (fixture.store.read(session) as SnapshotStoreRead.Hit).slices)
			assertEquals(emptyMap<String, CachedSlice>(), (fixture.store.read(replacement) as SnapshotStoreRead.Hit).slices)
			assertEquals(DataState.Loading, fixture.repository.observeSchedule(range).current)
		} finally {
			release.countDown()
			executor.shutdownNow()
		}
	}

	@Test
	fun cachedScheduleSurvivesRepositoryRecreation() {
		val fixture = Fixture()
		val model = ScheduleModel(1, 1, listOf(ScheduleDay("Monday", false, false, listOf(ScheduleLesson("id", "Math", "09:00", "12", null, null, null, null)))))
		fixture.gateway.scheduleResult = GatewayReadResult.Success(model)
		fixture.repository.refreshSchedule(range)
		fixture.gateway.scheduleResult = GatewayReadResult.Failure(AppError.Offline)
		val restarted = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })
		restarted.refreshSchedule(range)
		val state = restarted.observeSchedule(range).current as DataState.Error
		assertEquals(model, state.snapshot?.value)
		assertEquals(capturedAt, state.snapshot?.capturedAt)
	}

	@Test
	fun cachedGradesPreserveNestedSchedulesAndScoreEntries() {
		val fixture = Fixture()
		val model = GradesModel(1, listOf(GradeSubject(
			subjectName = "Math",
			finalScore = "8",
			schedules = listOf(GradeSchedule("lesson-1", "14.11.2026", "09:00", 10, "regular", "8")),
			scoreEntries = listOf(GradeScoreEntry("FO", "8", "10")),
		)))
		fixture.gateway.gradesResult = GatewayReadResult.Success(model)
		fixture.repository.refreshGrades("2")
		assertEquals(model, (fixture.repository.observeGrades("2").current as DataState.Ready).snapshot.value)
		fixture.gateway.gradesResult = GatewayReadResult.Failure(AppError.Offline)
		val restarted = SchoolRepositoryImpl(fixture.gateway, fixture.sessions, fixture.store, { capturedAt })
		restarted.refreshGrades("2")
		assertEquals(model, (restarted.observeGrades("2").current as DataState.Error).snapshot?.value)
	}

	@Test
	fun cachedOfflineDataIsStaleAndRetainsItsLastSuccessTimestamp() {
		val fixture = Fixture()
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(3))
		fixture.repository.refreshDiary(range)
		fixture.gateway.diaryResult = GatewayReadResult.Failure(AppError.Offline)
		fixture.repository.refreshDiary(range)
		val state = fixture.repository.observeDiary(range).current
		assertTrue(state is DataState.Error)
		assertEquals(capturedAt, (state as DataState.Error).snapshot!!.capturedAt)
		assertTrue(fixture.events.any { it == RepositoryEvent.Toast(AppError.Offline) })
	}

	@Test
	fun successfulEmptyResultWithoutCacheIsNotAnError() {
		val fixture = Fixture()
		fixture.gateway.diaryResult = GatewayReadResult.Empty
		fixture.repository.refreshDiary(range)
		assertEquals(DataState.Empty, fixture.repository.observeDiary(range).current)
		assertFalse(fixture.events.any { it is RepositoryEvent.Toast })
	}

	@Test
	fun failedRefreshDoesNotReplaceCompleteSnapshot() {
		val fixture = Fixture()
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(4))
		fixture.repository.refreshDiary(range)
		fixture.gateway.diaryResult = GatewayReadResult.Failure(AppError.InvalidResponse)
		fixture.repository.refreshDiary(range)
		val state = fixture.repository.observeDiary(range).current as DataState.Error
		assertEquals(DiaryModel(4), state.snapshot!!.value)
	}

	@Test
	fun updatingOneSliceLeavesOtherSlicesInTheAtomicCache() {
		val fixture = Fixture()
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(2))
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(5, 2))
		fixture.repository.refreshDiary(range)
		fixture.repository.refreshSchedule(range)
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(6))
		fixture.repository.refreshDiary(range)
		assertEquals(DiaryModel(6), (fixture.repository.observeDiary(range).current as DataState.Ready).snapshot.value)
		assertEquals(ScheduleModel(5, 2), (fixture.repository.observeSchedule(range).current as DataState.Ready).snapshot.value)
		assertEquals(2, fixture.store.read(session).let { (it as SnapshotStoreRead.Hit).slices.size })
	}

	@Test
	fun timeoutEmitsErrorAndKeepsCachedValue() {
		val fixture = Fixture()
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(1))
		fixture.repository.refreshDiary(range)
		fixture.gateway.diaryResult = GatewayReadResult.Failure(AppError.Timeout)
		fixture.repository.refreshDiary(range)
		val state = fixture.repository.observeDiary(range).current as DataState.Error
		assertEquals(AppError.Timeout, state.error)
		assertEquals(DiaryModel(1), state.snapshot!!.value)
	}

	@Test
	fun lateResponseFromOldGenerationCannotWriteOrEmit() {
		val fixture = Fixture()
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		fixture.gateway.diaryCall = {
			started.countDown()
			release.await(2, TimeUnit.SECONDS)
			GatewayReadResult.Success(DiaryModel(99))
		}
		val worker = Thread { fixture.repository.refreshDiary(range) }
		worker.start()
		assertTrue(started.await(2, TimeUnit.SECONDS))
		fixture.sessions.active = ActiveSession(account, Generation(2))
		release.countDown()
		worker.join(2_000)
		assertTrue(fixture.store.read(ActiveSession(account, Generation(2))) is SnapshotStoreRead.Hit && (fixture.store.read(ActiveSession(account, Generation(2))) as SnapshotStoreRead.Hit).slices.isEmpty())
		assertFalse(fixture.events.any { it is RepositoryEvent.Toast })
	}

	@Test
	fun failedAtomicWriteLeavesPreviousFullCacheUntouched() {
		val fixture = Fixture()
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(2))
		fixture.gateway.scheduleResult = GatewayReadResult.Success(ScheduleModel(2, 1))
		fixture.repository.refreshDiary(range)
		fixture.repository.refreshSchedule(range)
		val before = fixture.store.read(session)
		fixture.store.failWrites = true
		fixture.gateway.diaryResult = GatewayReadResult.Success(DiaryModel(8))
		fixture.repository.refreshDiary(range)
		assertEquals(before, fixture.store.read(session))
	}

	@Test
	fun gradesDiagnosticsDistinguishSerializationAndFailedStorage() {
		val messages = mutableListOf<String>()
		val previous = DiaryDiagnostics.sink
		try {
			DiaryDiagnostics.sink = { messages.add(it) }
			val fixture = Fixture()
			fixture.store.failWrites = true
			fixture.gateway.gradesResult = GatewayReadResult.Success(GradesModel(0))
			fixture.repository.refreshGrades("private-period")
			assertTrue(messages.any { it.contains("stage=SERIALIZE outcome=SUCCESS") })
			assertTrue(messages.any { it.contains("stage=SNAPSHOT outcome=FAILURE") })
			assertTrue(fixture.repository.observeGrades("private-period").current is DataState.Ready)
			assertFalse(messages.joinToString().contains("private"))
		} finally {
			DiaryDiagnostics.sink = previous
		}
	}

	private inner class Fixture {
		val sessions = FakeSessionAccess(session)
		val store = MemorySnapshotStore()
		val gateway = FakeGateway().also { gateway -> gateway.onRefresh = { sessions.expired = false } }
		val events = mutableListOf<RepositoryEvent>()
		val repository = SchoolRepositoryImpl(gateway, sessions, store, { capturedAt }).also { it.events().observe { events += it } }
	}
}

private class LockedFakeSessionAccess(
	private val delegate: FakeSessionAccess,
	private val lock: java.util.concurrent.locks.ReentrantLock,
) : SessionAccess {
	override fun currentSession(): ActiveSession? = lock.run { lock(); try { delegate.currentSession() } finally { unlock() } }
	override fun tokenFor(session: ActiveSession): String? = lock.run { lock(); try { delegate.tokenFor(session) } finally { unlock() } }
	override fun <T> withSessionLock(block: () -> T): T = lock.run { lock(); try { block() } finally { unlock() } }
}

private class FakeSessionAccess(@Volatile var active: ActiveSession?) : SessionAccess {
	@Volatile var expired = false
	@Volatile var lastToken: String? = null
	override fun currentSession() = active
	override fun tokenFor(session: ActiveSession): String? {
		if (active != session || expired) return null
		return "refreshed-token".also { lastToken = it }
	}
	override fun <T> withSessionLock(block: () -> T): T = synchronized(this) { block() }
}

private class FakeGateway : RepositoryGateway {
	var diaryResult: GatewayReadResult<DiaryModel> = GatewayReadResult.Failure(AppError.Offline)
	var scheduleResult: GatewayReadResult<ScheduleModel> = GatewayReadResult.Failure(AppError.Offline)
	var gradesResult: GatewayReadResult<GradesModel> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	var journalResult: GatewayReadResult<JournalGradesModel> = GatewayReadResult.Failure(AppError.UnsupportedContract)
	var diaryCall: (() -> GatewayReadResult<DiaryModel>)? = null
	var scheduleCall: (() -> GatewayReadResult<ScheduleModel>)? = null
	var gradesCall: (() -> GatewayReadResult<GradesModel>)? = null
	var onRefresh: (() -> Unit)? = null
	var refreshResult = false
	var refreshCalls = 0
	var scheduleCalls = 0
	var comparisonCalls = 0
	var comparisonCall: (() -> GatewayReadResult<GradeComparison>)? = null
	override fun refreshSession(session: ActiveSession): Boolean { refreshCalls++; if (refreshResult) onRefresh?.invoke(); return refreshResult }
	override fun gradeComparison(context: ReadContext, uuid: String, type: String): GatewayReadResult<GradeComparison> { comparisonCalls++; return comparisonCall?.invoke() ?: GatewayReadResult.Failure(AppError.UnsupportedContract) }
	override fun home(context: ReadContext) = GatewayReadResult.Failure<HomeModel>(AppError.UnsupportedContract)
	override fun diary(context: ReadContext) = diaryCall?.invoke() ?: diaryResult
	override fun schedule(context: ReadContext): GatewayReadResult<ScheduleModel> { scheduleCalls++; return scheduleCall?.invoke() ?: scheduleResult }
	override fun grades(context: ReadContext) = gradesCall?.invoke() ?: gradesResult
	override fun homeworks(context: ReadContext) = GatewayReadResult.Failure<HomeworksModel>(AppError.UnsupportedContract)
	override fun journalGrades(context: ReadContext) = journalResult
	override fun profile() = GatewayReadResult.Failure<ProfileModel>(AppError.UnsupportedContract)
	override fun logout() = GatewayReadResult.Success(Unit)
}

private class MemorySnapshotStore : SnapshotStore {
	private val values = mutableMapOf<ActiveSession, Map<String, CachedSlice>>()
	var failWrites = false
	override fun read(session: ActiveSession): SnapshotStoreRead = SnapshotStoreRead.Hit(values[session].orEmpty())
	override fun write(session: ActiveSession, slices: Map<String, CachedSlice>): Boolean {
		if (failWrites) return false
		values[session] = slices.mapValues { (_, value) -> value.copy(payload = value.payload.copyOf()) }
		return true
	}
}
