package org.materialclass.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

interface NotificationWorkScheduler {
	fun schedule()
	fun cancel()
}

object NotificationSchedulePolicy {
	const val REPEAT_INTERVAL_HOURS = 6L
}

class NotificationScheduler(private val context: Context, private val intervalMinutes: Long = 360) : NotificationWorkScheduler {
	override fun schedule() {
		val request = PeriodicWorkRequestBuilder<NotificationWorker>(
			intervalMinutes.coerceAtLeast(15),
			TimeUnit.MINUTES,
		)
			.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
			.build()
		WorkManager.getInstance(context).enqueueUniquePeriodicWork(
			WORK_NAME,
			ExistingPeriodicWorkPolicy.UPDATE,
			request,
		)
	}

	override fun cancel() {
		WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
	}

	private companion object {
		const val WORK_NAME = "materialclass-notifications"
	}
}

class NotificationLifecycle(
	private val scheduler: NotificationWorkScheduler,
	private val publisher: NotificationPublisher,
	private val state: NotificationStateStore? = null,
	private val cancelWorker: () -> Unit = {},
) {
	fun onSessionStarted(preferences: NotificationPreferences) {
		if (preferences.newGradeEnabled || preferences.homeworkEnabled) scheduler.schedule() else scheduler.cancel()
	}

	fun onSettingsChanged(preferences: NotificationPreferences) {
		onSessionStarted(preferences)
	}

	fun onLogout() {
		cancelWorker()
		scheduler.cancel()
		state?.clear()
		publisher.cancelAll()
	}

	fun onExpiration() {
		cancelWorker()
		scheduler.cancel()
		state?.clear()
		publisher.cancelAll()
	}
}

class AndroidNotificationPublisher(private val context: Context) : NotificationPublisher {
	init {
		if (android.os.Build.VERSION.SDK_INT >= 26) {
			val manager = context.getSystemService(NotificationManager::class.java)
			manager.createNotificationChannel(
				NotificationChannel(
					CHANNEL_ID,
					context.getString(org.materialclass.R.string.notification_channel_name),
					NotificationManager.IMPORTANCE_DEFAULT,
				),
			)
		}
	}

	override fun publish(item: NotificationItem): NotificationPublishResult {
		if (android.os.Build.VERSION.SDK_INT >= 33 &&
			context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
		) return NotificationPublishResult.PERMISSION_DENIED
		if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return NotificationPublishResult.PERMISSION_DENIED
		val subject = notificationSubject(item.title, context.resources.configuration.locales[0].language)
		val title = when (item.category) {
			NotificationCategory.NEW_GRADE -> if (subject == null) context.getString(org.materialclass.R.string.notification_new_grade) else context.getString(org.materialclass.R.string.notification_new_grade_subject, subject)
			NotificationCategory.HOMEWORK -> if (subject == null) context.getString(org.materialclass.R.string.notification_homework) else context.getString(org.materialclass.R.string.notification_homework_subject, subject)
		}
		return try {
			NotificationManagerCompat.from(context).notify(
				item.stableId.hashCode(),
				NotificationCompat.Builder(context, CHANNEL_ID)
					.setSmallIcon(android.R.drawable.ic_dialog_info)
					.setContentTitle(title)
					.setContentText(item.body)
					.setAutoCancel(true)
					.build(),
			)
			NotificationPublishResult.PUBLISHED
		} catch (_: SecurityException) {
			NotificationPublishResult.PERMISSION_DENIED
		} catch (_: Exception) {
			NotificationPublishResult.FAILED
		}
	}

	override fun cancelAll() {
		NotificationManagerCompat.from(context).cancelAll()
	}

	private companion object {
		const val CHANNEL_ID = "materialclass-updates"
	}
}

internal fun notificationSubject(subject: String, language: String): String? {
	val name = subject.trim().takeIf { it.isNotEmpty() } ?: return null
	if (language != "ru") return name
	return mapOf(
		"математика" to "математике",
		"алгебра" to "алгебре",
		"геометрия" to "геометрии",
		"физика" to "физике",
		"химия" to "химии",
		"биология" to "биологии",
		"история" to "истории",
		"география" to "географии",
		"информатика" to "информатике",
		"русский язык" to "русскому языку",
		"английский язык" to "английскому языку",
		"казахский язык" to "казахскому языку",
		"литература" to "литературе",
		"физическая культура" to "физической культуре",
	)[name.lowercase(java.util.Locale.ROOT)] ?: "предмету «$name»"
}

class NotificationWorker(
	context: Context,
	params: WorkerParameters,
) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val runtime = (applicationContext as org.materialclass.app.MaterialClassApplication).runtime
		val cacheSuccess = runtime.refreshBackgroundCache()
		val notificationResult = runtime.runBackgroundNotifications()
		return if (!cacheSuccess || notificationResult.status in setOf(NotificationRunStatus.OFFLINE, NotificationRunStatus.FAILED)) Result.retry() else Result.success()
	}
}
