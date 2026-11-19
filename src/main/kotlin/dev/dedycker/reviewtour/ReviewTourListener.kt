package dev.dedycker.reviewtour

import com.intellij.util.messages.Topic

/** Published (on the EDT) whenever the review view or the current session changes. */
fun interface ReviewTourListener {
    fun stateChanged()

    companion object {
        @JvmField
        @Topic.ProjectLevel
        val TOPIC: Topic<ReviewTourListener> = Topic.create("Review Tour state", ReviewTourListener::class.java)
    }
}
