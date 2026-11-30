package org.materialclass.notifications

import org.junit.Assert.assertEquals
import org.junit.Test
import org.materialclass.data.AccountId
import org.materialclass.data.ActiveSession
import org.materialclass.data.Generation
import org.materialclass.data.SessionAccess

class NotificationEventSimulationTest {
	private val active = ActiveSession(AccountId("synthetic"), Generation(1))
	private var current: ActiveSession? = active
	private val sessions = object : SessionAccess {
		override fun currentSession() = current
		override fun tokenFor(session: ActiveSession) = if (current == session) "token" else null
		override fun <T> withSessionLock(block: () -> T) = block()
	}
	private val published = mutableListOf<NotificationItem>()
	private val publisher = object : NotificationPublisher {
		override fun publish(item: NotificationItem): NotificationPublishResult {
			published += item
			return NotificationPublishResult.PUBLISHED
		}
		override fun cancelAll() = Unit
	}
	private val simulation = NotificationEventSimulation(sessions, publisher)
	private val session = NotificationSession(active, true)
	private val enabled = NotificationPreferences(newGradeEnabled = true, homeworkEnabled = true)

	@Test
	fun eventsPassThroughProductionMappingAndCanBeRepeated() {
		assertEquals(1, simulation.run(NotificationCategory.NEW_GRADE, session, enabled, true).publishedCount)
		assertEquals(1, simulation.run(NotificationCategory.HOMEWORK, session, enabled, true).publishedCount)
		assertEquals(1, simulation.run(NotificationCategory.NEW_GRADE, session, enabled, true).publishedCount)
		assertEquals(listOf(NotificationCategory.NEW_GRADE, NotificationCategory.HOMEWORK, NotificationCategory.NEW_GRADE), published.map { it.category })
		assertEquals("5", published.first().body)
		assertEquals("Sample homework", published[1].body)
	}

	@Test
	fun respectsPreferencesPermissionAndSession() {
		assertEquals(0, simulation.run(NotificationCategory.NEW_GRADE, session, NotificationPreferences(), true).publishedCount)
		assertEquals(NotificationRunStatus.PERMISSION_DENIED, simulation.run(NotificationCategory.HOMEWORK, session, enabled, false).status)
		assertEquals(NotificationRunStatus.NO_SESSION, simulation.run(NotificationCategory.HOMEWORK, null, enabled, true).status)
		assertEquals(NotificationRunStatus.NO_TOKEN, simulation.run(NotificationCategory.HOMEWORK, NotificationSession(active, false), enabled, true).status)
		current = null
		assertEquals(NotificationRunStatus.STALE_GENERATION, simulation.run(NotificationCategory.HOMEWORK, session, enabled, true).status)
		assertEquals(0, published.size)
	}
}
