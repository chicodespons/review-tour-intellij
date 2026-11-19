package dev.dedycker.reviewtour.claude

import dev.dedycker.reviewtour.core.DecodeResult
import dev.dedycker.reviewtour.core.Flow
import dev.dedycker.reviewtour.core.LineRange
import dev.dedycker.reviewtour.core.Repository
import dev.dedycker.reviewtour.core.Scope
import dev.dedycker.reviewtour.core.Step
import dev.dedycker.reviewtour.core.Tour
import dev.dedycker.reviewtour.core.TourJson
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Keeps the bundled SKILL.md and schema in sync with the spec and the Kotlin model. */
class BundledSkillTest {

    private val skill = BundledSkill.skill()
    private val schema = Json.parseToJsonElement(BundledSkill.schema()).jsonObject

    private fun frontmatter(): Map<String, String> {
        val block = skill.removePrefix("---\n").substringBefore("\n---\n")
        return block.lines().filter { ':' in it }.associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
    }

    @Test
    fun `frontmatter names the skill and restricts tools to reading git and writing tours`() {
        val fm = frontmatter()
        assertEquals("review-tour", fm["name"])
        assertEquals("true", fm["disable-model-invocation"])
        val skillTools = fm.getValue("allowed-tools").split(", ").toSet()
        // Same tools as the plugin passes on its own runs (which may also edit an invalid tour file).
        assertEquals(ClaudeCliRunner.TOUR_TOOLS.toSet() - "Edit(.review-tours/**)", skillTools)
        // Every git command works from Bash and from PowerShell (Claude Code's shell on Windows).
        skillTools.filter { it.startsWith("Bash(git ") }.forEach { assertTrue(it.replace("Bash(", "PowerShell(") in skillTools, it) }
        assertTrue(skillTools.none { it.startsWith("Write(") && !it.startsWith("Write(.review-tours/") })
    }

    @Test
    fun `skill has a version marker and uses the session id and arguments`() {
        assertNotNull(SkillInstaller.skillVersion(skill))
        assertTrue("\${CLAUDE_SESSION_ID}" in skill)
        assertTrue("\$ARGUMENTS" in skill)
    }

    @Test
    fun `example tour in the skill decodes with the model`() {
        val json = skill.substringAfter("```json\n").substringBefore("\n```")
        val tour = assertInstanceOf(DecodeResult.Ok::class.java, TourJson.decodeTour(json)).value as Tour
        assertEquals(listOf("s1", "s2"), tour.steps.map { it.id })
    }

    @Test
    fun `schema required and property names match the Kotlin model`() {
        val defs = schema.getValue("\$defs").jsonObject
        assertMatches(Tour.serializer().descriptor, schema)
        assertMatches(Scope.serializer().descriptor, defs.getValue("scope").jsonObject)
        assertMatches(Flow.serializer().descriptor, defs.getValue("flow").jsonObject)
        assertMatches(Step.serializer().descriptor, defs.getValue("step").jsonObject)
        assertMatches(LineRange.serializer().descriptor, defs.getValue("step").jsonObject.prop("range"))
        assertMatches(Repository.serializer().descriptor, schema.prop("repository"))
    }

    @Test
    fun `schema enums match the model enums`() {
        val defs = schema.getValue("\$defs").jsonObject
        assertEquals(
            listOf("uncommitted", "staged", "commit", "range", "branch", "snapshot"),
            defs.getValue("scope").jsonObject.prop("type").getValue("enum").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            listOf("change", "context"),
            defs.getValue("step").jsonObject.prop("kind").getValue("enum").jsonArray.map { it.jsonPrimitive.content },
        )
    }

    private fun JsonObject.prop(name: String): JsonObject = getValue("properties").jsonObject.getValue(name).jsonObject

    @OptIn(ExperimentalSerializationApi::class)
    private fun assertMatches(descriptor: SerialDescriptor, schemaObject: JsonObject) {
        val required = (0 until descriptor.elementsCount).filterNot { descriptor.isElementOptional(it) }.map { descriptor.getElementName(it) }
        val declaredRequired = schemaObject.getValue("required").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(required.toSet(), declaredRequired.toSet(), "required of ${descriptor.serialName}")
        assertEquals(descriptor.elementNames.toSet(), schemaObject.getValue("properties").jsonObject.keys, "properties of ${descriptor.serialName}")
    }
}
