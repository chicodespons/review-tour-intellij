package dev.dedycker.reviewtour.settings

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import com.intellij.ui.dsl.builder.toNullableProperty
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.claude.SkillLocation

class ReviewTourConfigurable : BoundConfigurable(message("settings.title")) {

    override fun createPanel(): DialogPanel {
        val options = ReviewTourSettings.getInstance().state
        return panel {
            group(message("settings.group.claude")) {
                row(message("settings.claudePath")) {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.singleFile().withTitle(message("settings.claudePath.browse")))
                        .bindText({ options.claudePath.orEmpty() }, { options.claudePath = it })
                        .align(AlignX.FILL)
                        .comment(message("settings.claudePath.comment"))
                }
                row(message("settings.skillLocation")) {
                    comboBox(SkillLocation.entries, com.intellij.ui.SimpleListCellRenderer.create("") {
                        when (it) {
                            SkillLocation.PROJECT -> message("settings.skillLocation.project")
                            SkillLocation.USER -> message("settings.skillLocation.user")
                            null -> ""
                        }
                    }).bindItem({ options.skillLocation }, { options.skillLocation = it ?: SkillLocation.PROJECT })
                }
                row(message("settings.model")) {
                    comboBox(listOf("", "sonnet", "opus", "haiku"), com.intellij.ui.SimpleListCellRenderer.create("") {
                        if (it.isNullOrEmpty()) message("settings.model.default") else it
                    }).applyToComponent { isEditable = true }
                        .bindItem({ options.model.orEmpty() }, { options.model = it?.trim().orEmpty() })
                        .comment(message("settings.model.comment"))
                }
                row(message("settings.warnAboveHunks")) {
                    intTextField(0..100_000).bindIntText({ options.warnAboveHunks }, { options.warnAboveHunks = it })
                        .comment(message("settings.warnAboveHunks.comment"))
                }
                row {
                    checkBox(message("settings.useBare")).bindSelected({ options.useBare }, { options.useBare = it })
                        .comment(message("settings.useBare.comment"))
                }
                row(message("settings.buildCommands")) {
                    textArea().rows(3).align(AlignX.FILL)
                        .bindText({ options.buildCommands.orEmpty() }, { options.buildCommands = it })
                        .comment(message("settings.buildCommands.comment"))
                }
            }
            group(message("settings.group.tours")) {
                row {
                    checkBox(message("settings.shareTours")).bindSelected({ options.shareTours }, { options.shareTours = it })
                        .comment(message("settings.shareTours.comment"))
                }
                row(message("settings.ignorePatterns")) {
                    textArea().rows(4).align(AlignX.FILL)
                        .bindText({ options.ignorePatterns.orEmpty() }, { options.ignorePatterns = it })
                        .comment(message("settings.ignorePatterns.comment"))
                }
                row(message("settings.deleteAfterDays")) {
                    intTextField(0..3650).bindIntText({ options.deleteToursAfterDays }, { options.deleteToursAfterDays = it })
                        .comment(message("settings.deleteAfterDays.comment"))
                }
            }
            group(message("settings.group.view")) {
                row {
                    checkBox(message("settings.ghostLines")).bindSelected({ options.showGhostLines }, { options.showGhostLines = it })
                }
                row {
                    checkBox(message("settings.preferSideBySide")).bindSelected({ options.preferSideBySide }, { options.preferSideBySide = it })
                }
            }
        }
    }
}
