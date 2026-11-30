package org.materialclass.notifications

import java.time.LocalDate
import java.util.UUID
import org.materialclass.api.GatewayReadResult
import org.materialclass.api.ReadContext
import org.materialclass.data.DateRange
import org.materialclass.data.HomeworkItem
import org.materialclass.data.HomeworksModel
import org.materialclass.data.JournalGrade
import org.materialclass.data.JournalGradesModel
import org.materialclass.data.SessionAccess

internal class NotificationEventSimulation(
	private val sessions: SessionAccess,
	private val publisher: NotificationPublisher,
) {
	fun run(
		category: NotificationCategory,
		session: NotificationSession?,
		preferences: NotificationPreferences,
		permissionGranted: Boolean,
		id: String = UUID.randomUUID().toString(),
		homework: String = "Sample homework",
		currentPreferences: () -> NotificationPreferences = { preferences },
	): NotificationRunResult {
		var eventPublished = false
		val date = LocalDate.now()
		val source = ProductionNotificationDataSource(
			sessions,
			{ token, _ -> ReadContext(token) },
			{ DateRange(date, date) },
			{
				GatewayReadResult.Success(JournalGradesModel(
					if (eventPublished && category == NotificationCategory.NEW_GRADE) listOf(JournalGrade(id, null, null, null, null, null, "5")) else emptyList(),
					1,
					0,
				))
			},
			{
				GatewayReadResult.Success(HomeworksModel(
					if (eventPublished && category == NotificationCategory.HOMEWORK) listOf(HomeworkItem(id, "Homework", null, homework, date.toString(), false)) else emptyList(),
				))
			},
		)
		val selected = NotificationPreferences(
			newGradeEnabled = category == NotificationCategory.NEW_GRADE && preferences.newGradeEnabled,
			homeworkEnabled = category == NotificationCategory.HOMEWORK && preferences.homeworkEnabled,
		)
		val runner = NotificationWorkerRunner(source, NotificationProcessor(InMemoryNotificationStateStore(), publisher, sessions), { sessions.currentSession() == it })
		val baseline = runner.run(session, selected, permissionGranted, currentPreferences)
		if (baseline.status != NotificationRunStatus.BASELINE) return baseline
		eventPublished = true
		return runner.run(session, selected, permissionGranted, currentPreferences)
	}
}
