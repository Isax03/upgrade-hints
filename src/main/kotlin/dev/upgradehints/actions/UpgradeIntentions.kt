package dev.upgradehints.actions

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import dev.upgradehints.hints.Hint
import dev.upgradehints.hints.Hints
import dev.upgradehints.inspection.DependencyUpgradeInspection
import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Ecosystem
import dev.upgradehints.model.UpdateType

private fun hintAtCaret(editor: Editor?, file: PsiFile?): Hint? {
    if (editor == null || file == null) return null
    return Hints.hintAtLine(file.virtualFile ?: file.originalFile.virtualFile, file.name, editor.document, editor.caretModel.offset)
}

/**
 * "Upgrade to X" on the line of a declaration, one intention per kind of upgrade so that the
 * major, minor and patch choices all show in the Alt+Enter menu at once.
 */
abstract class UpgradeIntention(private val type: UpdateType) : IntentionAction {
    @Volatile
    private var text: String = familyName

    override fun getText(): String = text

    override fun getFamilyName(): String = "Upgrade dependency (${type.label})"

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        val hint = hintAtCaret(editor, file) ?: return false
        val version = hint.upgrades[type] ?: return false
        // On the version itself the inspection already offers the same fix; don't list it twice.
        val span = hint.declaration.versionSpan
        if (editor!!.caretModel.offset in span.start..span.end && DependencyUpgradeInspection.isEnabled(project, file!!)) {
            return false
        }
        text = "Upgrade ${hint.declaration.label} to $version (${type.label})"
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        val hint = hintAtCaret(editor, file) ?: return
        val version = hint.upgrades[type] ?: return
        val span = hint.declaration.versionSpan
        editor!!.document.replaceString(span.start, span.end, version)
    }

    override fun startInWriteAction(): Boolean = true
}

class UpgradeMajorIntention : UpgradeIntention(UpdateType.MAJOR)
class UpgradeMinorIntention : UpgradeIntention(UpdateType.MINOR)
class UpgradePatchIntention : UpgradeIntention(UpdateType.PATCH)
class UpgradePrereleaseIntention : UpgradeIntention(UpdateType.PRERELEASE)

/** Opens the artifact's page: Maven Central for libraries, the Plugin Portal for Gradle plugins. */
class OpenArtifactPageIntention : IntentionAction {
    @Volatile
    private var text: String = familyName

    override fun getText(): String = text

    override fun getFamilyName(): String = "Open dependency page"

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean {
        val hint = hintAtCaret(editor, file) ?: return false
        if (hint.declaration.coordinates.size != 1) return false
        val coordinate = hint.declaration.coordinates.single()
        text = page(coordinate).first
        return true
    }

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        val coordinate = hintAtCaret(editor, file)?.declaration?.coordinates?.singleOrNull() ?: return
        BrowserUtil.browse(page(coordinate).second)
    }

    /** The action text and the URL of a package's public page. */
    private fun page(coordinate: Coordinate): Pair<String, String> = when {
        coordinate.ecosystem == Ecosystem.NPM ->
            "Open $coordinate on npmjs.com" to "https://www.npmjs.com/package/${coordinate.artifact}"
        coordinate.isGradlePluginMarker ->
            "Open ${coordinate.group} on Gradle Plugin Portal" to "https://plugins.gradle.org/plugin/${coordinate.group}"
        else ->
            "Open $coordinate on Maven Central" to "https://central.sonatype.com/artifact/${coordinate.group}/${coordinate.artifact}"
    }

    override fun generatePreview(project: Project, editor: Editor, file: PsiFile): IntentionPreviewInfo =
        IntentionPreviewInfo.EMPTY

    override fun startInWriteAction(): Boolean = false
}
