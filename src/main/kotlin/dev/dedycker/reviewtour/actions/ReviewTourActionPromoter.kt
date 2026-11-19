package dev.dedycker.reviewtour.actions

import com.intellij.openapi.actionSystem.ActionPromoter
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import dev.dedycker.reviewtour.ReviewTourService

/**
 * Alt+↑/↓ are also bound to *Previous/Next Method*. While a review is open, our actions win;
 * without a review they are disabled and the IDE's own actions run as usual.
 */
class ReviewTourActionPromoter : ActionPromoter {
    override fun promote(actions: List<AnAction>, context: DataContext): List<AnAction> {
        val project = CommonDataKeys.PROJECT.getData(context) ?: return emptyList()
        if (ReviewTourService.getInstance(project).session == null) return emptyList()
        return actions.filterIsInstance<ReviewAction>()
    }
}
