package org.materialclass.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.materialclass.api.GatewayReadResult
import org.materialclass.data.*
import org.materialclass.ui.theme.MaterialClassTheme

class DiaryQuarterTest {
	@get:Rule
	val composeRule = createAndroidComposeRule<ComponentActivity>()

	@Test
	fun initialCurrentQuarterLoadsAndFutureQuarterShowsMessageWithoutGradesRequest() {
		val repository = QuarterRepository()
		val selected = CopyOnWriteArrayList<String>()
		val viewModel = SchoolViewModel(repository, initialGradesPeriod = "1", onGradesPeriod = { selected.add(it) })
		composeRule.setContent {
			DiaryScreen(PaddingValues(0.dp), { it }, viewModel, AppNavigator(AppRoute.Diary)) {}
		}
		composeRule.waitUntil(5_000) { repository.requested.contains("2") }
		composeRule.runOnIdle {
			assertEquals("2", viewModel.gradesPeriod)
			assertEquals(listOf("2"), selected.toList())
			viewModel.selectGradesPeriod("3")
		}
		composeRule.waitUntil(5_000) { viewModel.quarterNotStarted }
		composeRule.onNodeWithText("quarter_not_started").assertIsDisplayed()
		composeRule.runOnIdle { assertEquals(false, repository.requested.contains("3")) }
	}

	@Test
	fun quarterPickerUsesDistinctColorsAndExposesSelection() {
		val repository = QuarterRepository()
		val viewModel = SchoolViewModel(repository, initialGradesPeriod = "1")
		val mode = mutableStateOf(ThemeMode.LIGHT)
		var selectedColor = Color.Unspecified
		var unselectedColor = Color.Unspecified
		var trackColor = Color.Unspecified
		composeRule.setContent {
			MaterialClassTheme(mode.value) {
				selectedColor = MaterialTheme.colorScheme.primary
				unselectedColor = MaterialTheme.colorScheme.surfaceContainerHighest
				trackColor = MaterialTheme.colorScheme.surfaceContainer
				DiaryScreen(PaddingValues(0.dp), { it }, viewModel, AppNavigator(AppRoute.Diary)) {}
			}
		}
		composeRule.waitUntil(5_000) { viewModel.gradesPeriod == "2" }
		for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.BLACK)) {
			composeRule.runOnIdle { mode.value = theme }
			composeRule.waitForIdle()
			assertNotEquals(trackColor, unselectedColor)
			val selected = composeRule.onNodeWithText("2").assertIsSelected().captureToImage().toPixelMap()
			val unselected = composeRule.onNodeWithText("1").assertIsNotSelected().captureToImage().toPixelMap()
			assertEquals(selectedColor, selected[selected.width / 2, 2])
			assertEquals(unselectedColor, unselected[unselected.width / 2, 2])
		}
		composeRule.onNodeWithText("1").performClick().assertIsSelected()
		composeRule.onNodeWithText("2").assertIsNotSelected()
	}

	@Test
	fun currentQuarterIsSelectedAfterPeriodsRequestRecovers() {
		val repository = QuarterRepository(failFirstPeriodsRequest = true)
		val viewModel = SchoolViewModel(repository, initialGradesPeriod = "3")
		composeRule.runOnIdle { viewModel.loadGrades() }
		composeRule.waitUntil(5_000) { repository.periodRequests.get() == 1 }
		composeRule.waitForIdle()
		composeRule.runOnIdle { viewModel.loadGrades() }
		composeRule.waitUntil(5_000) { viewModel.gradesPeriod == "2" }
		composeRule.runOnIdle { assertEquals(false, viewModel.quarterNotStarted) }
	}

	@Test
	fun reloadingGradesKeepsCurrentStateAndSwitchingQuarterDoesNotShowOldData() {
		val repository = QuarterRepository(failFirstPeriodsRequest = true, cachedFirstQuarter = true)
		val viewModel = SchoolViewModel(repository, initialGradesPeriod = "1")
		composeRule.runOnIdle { viewModel.loadGrades() }
		composeRule.waitUntil(5_000) { viewModel.gradesState is DataState.Empty }
		composeRule.runOnIdle {
			viewModel.loadGrades()
			assertEquals(DataState.Empty, viewModel.gradesState)
			viewModel.selectGradesPeriod("2")
			assertEquals(DataState.Loading, viewModel.gradesState)
		}
	}

	private class QuarterRepository(private val failFirstPeriodsRequest: Boolean = false, private val cachedFirstQuarter: Boolean = false) : SchoolRepository {
		val requested = CopyOnWriteArrayList<String>()
		val periodRequests = java.util.concurrent.atomic.AtomicInteger()
		private val formatter = DateTimeFormatter.ofPattern("dd.MM.uuuu")
		override fun diaryPeriods(): GatewayReadResult<PeriodsModel> {
			if (periodRequests.incrementAndGet() == 1 && failFirstPeriodsRequest) return GatewayReadResult.Failure(org.materialclass.api.AppError.Network)
			val today = LocalDate.now()
			fun period(number: Int, start: Long, end: Long) = DiaryPeriod(number, today.plusDays(start).format(formatter), today.plusDays(end).format(formatter))
			return GatewayReadResult.Success(PeriodsModel(4, listOf(period(1, -100, -50), period(2, -30, 30), period(3, 40, 80), period(4, 90, 120))))
		}
		override fun observeHome() = RepositoryObservation<HomeModel>(DataState.Loading)
		override fun observeDiary(range: DateRange) = RepositoryObservation<DiaryModel>(DataState.Loading)
		override fun observeSchedule(range: DateRange) = RepositoryObservation<ScheduleModel>(DataState.Loading)
		override fun observeGrades(period: String) = RepositoryObservation<GradesModel>(if (cachedFirstQuarter && period == "1") DataState.Empty else DataState.Loading)
		override fun observeHomeworks() = RepositoryObservation<HomeworksModel>(DataState.Loading)
		override fun observeJournal(range: DateRange) = RepositoryObservation<JournalGradesModel>(DataState.Loading)
		override fun observeProfile() = RepositoryObservation<ProfileModel>(DataState.Loading)
		override fun refreshGrades(period: String) { requested.add(period) }
		override fun refreshHome() = Unit
		override fun refreshDiary(range: DateRange) = Unit
		override fun refreshSchedule(range: DateRange) = Unit
		override fun refreshHomeworks() = Unit
		override fun refreshJournal(range: DateRange) = Unit
		override fun refreshProfile() = Unit
		override fun logout() = Unit
	}
}
