package dev.dedycker.reviewtour.editor

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RevertServiceTest : BasePlatformTestCase() {

    private fun replace(old: String, new: String): List<Triple<Int, String, String>> {
        val document = EditorFactory.getInstance().createDocument(old)
        val events = mutableListOf<Triple<Int, String, String>>()
        document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                events += Triple(event.offset, event.oldFragment.toString(), event.newFragment.toString())
            }
        })
        WriteCommandAction.runWriteCommandAction(project) { RevertService.replaceChanged(document, new) }
        assertEquals(new, document.text)
        return events
    }

    /** RevertService relies on this order to flag the undo/redo of a revert as foreign changes. */
    fun testUndoPlaysMarkersBackwardsAndRedoForwards() {
        myFixture.configureByText("A.txt", "a\nb\n")
        val document = myFixture.editor.document
        val log = mutableListOf<String>()
        document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                log += "change"
            }
        })
        val undo = com.intellij.openapi.command.undo.UndoManager.getInstance(project)
        WriteCommandAction.writeCommandAction(project).withName("Revert Step 1").run<RuntimeException> {
            undo.undoableActionPerformed(object : com.intellij.openapi.command.undo.BasicUndoableAction(document) {
                override fun undo() { log += "before.undo" }
                override fun redo() { log += "before.redo" }
            })
            RevertService.replaceChanged(document, "a\nX\n")
            undo.undoableActionPerformed(object : com.intellij.openapi.command.undo.BasicUndoableAction(document) {
                override fun undo() { log += "after.undo" }
                override fun redo() { log += "after.redo" }
            })
        }
        log.clear()
        val fileEditor = com.intellij.openapi.fileEditor.ex.FileEditorManagerEx.getInstanceEx(project).getSelectedEditor(myFixture.file.virtualFile)
        undo.undo(fileEditor)
        assertEquals("a\nb\n", document.text)
        assertEquals(listOf("after.undo", "change", "before.undo"), log)
        log.clear()
        undo.redo(fileEditor)
        assertEquals("a\nX\n", document.text)
        assertEquals(listOf("before.redo", "change", "after.redo"), log)
    }

    fun testOnlyTheDifferingPartIsReplacedInOneChange() {
        assertEquals(listOf(Triple(2, "b", "X")), replace("a\nb\nc\nd\n", "a\nX\nc\nd\n"))
        assertEquals(listOf(Triple(2, "", "new\n")), replace("a\nc\n", "a\nnew\nc\n"))
        assertEquals(listOf(Triple(2, "b\n", "")), replace("a\nb\nc\n", "a\nc\n"))
        assertEquals(listOf(Triple(0, "abc", "")), replace("abc", ""))
    }
}
