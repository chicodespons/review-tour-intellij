package dev.dedycker.reviewtour.storage

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.settings.ReviewTourSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Deletes tours older than the configured number of days on startup (technical analysis §8). */
class TourCleanupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        val days = ReviewTourSettings.getInstance().state.deleteToursAfterDays
        if (days <= 0) return
        withContext(Dispatchers.IO) {
            runCatching { ReviewTourService.getInstance(project).repository.deleteOlderThan(Instant.now().minus(days.toLong(), ChronoUnit.DAYS)) }
        }
    }
}
