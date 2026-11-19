package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class TourValidatorTest {

    /** After-content in which the example tour is valid. */
    private val files: Map<String, List<String>> = mapOf(
        "src/main/kotlin/order/OrderController.kt" to fileWith(
            30, 18 to "    fun create(@RequestBody req: OrderRequest): ResponseEntity<OrderId> {",
        ),
        "src/main/kotlin/order/OrderService.kt" to fileWith(60, 47 to "    private fun validate(o: Order) {"),
    )

    private val validator = TourValidator { files[it] }

    @Test
    fun `example tour is valid`() {
        assertEquals(emptyList<ValidationError>(), validator.validate(TestTours.pizzaTour()))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTours")
    fun `reports semantic errors with their JSON path`(case: String, mutate: (Tour) -> Tour, expectedPath: String) {
        val errors = validator.validate(mutate(TestTours.pizzaTour()))
        assertEquals(listOf(expectedPath), errors.map { it.path }, "$case: $errors")
    }

    @Test
    fun `missing file stops further checks on that step`() {
        val tour = TestTours.pizzaTour().mapStep("s3") { it.copy(file = "src/Gone.kt", range = LineRange(500, 600)) }
        val errors = validator.validate(tour)
        assertEquals(listOf(ValidationError("$.flows[0].steps[1].file", "file not found in the after version: 'src/Gone.kt'")), errors)
    }

    @Test
    fun `structural validation skips content checks`() {
        val tour = TestTours.pizzaTour().mapStep("s3") { it.copy(file = "src/Gone.kt", what = null) }
        assertEquals(listOf("$.flows[0].steps[1].what"), validator.validate(tour, checkContent = false).map { it.path })
    }

    @Test
    fun `collects several errors at once`() {
        val tour = TestTours.pizzaTour()
            .copy(schemaVersion = 2)
            .mapStep("s1") { it.copy(explanation = null) }
            .mapStep("s3") { it.copy(what = "", why = null) }
        assertEquals(
            listOf("$.schemaVersion", "$.flows[0].steps[0].explanation", "$.flows[0].steps[1].what", "$.flows[0].steps[1].why"),
            validator.validate(tour).map { it.path },
        )
    }

    companion object {
        private fun fileWith(lineCount: Int, vararg lines: Pair<Int, String>): List<String> {
            val content = MutableList(lineCount) { "// line ${it + 1}" }
            lines.forEach { (n, text) -> content[n - 1] = text }
            return content
        }

        private fun Tour.mapStep(id: String, f: (Step) -> Step): Tour =
            copy(flows = flows.map { flow -> flow.copy(steps = flow.steps.map { if (it.id == id) f(it) else it }) })

        private fun case(name: String, path: String, mutate: (Tour) -> Tour) = Arguments.of(name, mutate, path)

        @JvmStatic
        fun invalidTours(): List<Arguments> = listOf(
            case("unsupported schema version", "$.schemaVersion") { it.copy(schemaVersion = 2) },
            case("blank title", "$.title") { it.copy(title = " ") },
            case("createdAt not ISO", "$.createdAt") { it.copy(createdAt = "18/11/2026") },
            case("no flows", "$.flows") { it.copy(flows = emptyList()) },
            case("flow without steps", "$.flows[1].steps") {
                it.copy(flows = it.flows + Flow("admin", "Admin report", steps = emptyList()))
            },
            case("duplicate flow id", "$.flows[1].id") {
                it.copy(flows = it.flows + it.flows[0].copy(steps = listOf(it.flows[0].steps[0].copy(id = "s9"))))
            },
            case("duplicate step id", "$.flows[0].steps[1].id") { t -> t.mapStep("s3") { it.copy(id = "s1") } },
            case("change step without what", "$.flows[0].steps[1].what") { t -> t.mapStep("s3") { it.copy(what = null) } },
            case("change step without why", "$.flows[0].steps[1].why") { t -> t.mapStep("s3") { it.copy(why = " ") } },
            case("context step without explanation", "$.flows[0].steps[0].explanation") { t ->
                t.mapStep("s1") { it.copy(explanation = null) }
            },
            case("file not found", "$.flows[0].steps[1].file") { t -> t.mapStep("s3") { it.copy(file = "src/Nope.kt") } },
            case("windows path", "$.flows[0].steps[1].file") { t ->
                t.mapStep("s3") { it.copy(file = "src\\main\\kotlin\\order\\OrderService.kt") }
            },
            case("absolute path", "$.flows[0].steps[1].file") { t -> t.mapStep("s3") { it.copy(file = "/src/OrderService.kt") } },
            case("path escaping repo", "$.flows[0].steps[1].file") { t -> t.mapStep("s3") { it.copy(file = "../x/OrderService.kt") } },
            case("range starts at 0", "$.flows[0].steps[1].range.start") { t -> t.mapStep("s3") { it.copy(range = LineRange(0, 50)) } },
            case("range end before start", "$.flows[0].steps[1].range.end") { t -> t.mapStep("s3") { it.copy(range = LineRange(50, 42)) } },
            case("range past end of file", "$.flows[0].steps[1].range") { t -> t.mapStep("s3") { it.copy(range = LineRange(42, 61)) } },
            case("anchor outside range", "$.flows[0].steps[1].anchor") { t -> t.mapStep("s3") { it.copy(range = LineRange(48, 50)) } },
            case("anchor not in file", "$.flows[0].steps[1].anchor") { t -> t.mapStep("s3") { it.copy(anchor = "fun other() {") } },
            case("blank anchor", "$.flows[0].steps[1].anchor") { t -> t.mapStep("s3") { it.copy(anchor = "") } },
            case("uncommitted head not WORKTREE", "$.scope.head") { it.copy(scope = it.scope.copy(head = "abc123")) },
            case("staged head not INDEX", "$.scope.head") {
                it.copy(scope = it.scope.copy(type = ScopeType.STAGED, head = Scope.WORKTREE))
            },
            case("commit head is WORKTREE", "$.scope.head") { it.copy(scope = it.scope.copy(type = ScopeType.COMMIT)) },
            case("branch without baseBranch", "$.scope.baseBranch") { it.copy(scope = it.scope.copy(type = ScopeType.BRANCH)) },
            case("snapshot without parentTourId", "$.scope.parentTourId") {
                it.copy(scope = it.scope.copy(type = ScopeType.SNAPSHOT))
            },
            case("blank base", "$.scope.base") { it.copy(scope = it.scope.copy(base = "")) },
        )
    }

    @Test
    fun `anchor matches after trimming indentation`() {
        val tour = TestTours.pizzaTour().mapStep("s3") { it.copy(anchor = "private fun validate(o: Order) {") }
        assertEquals(emptyList<ValidationError>(), validator.validate(tour))
    }

    @Test
    fun `valid branch and snapshot scopes`() {
        val branch = TestTours.pizzaTour().let {
            it.copy(scope = Scope(ScopeType.BRANCH, "abc", Scope.WORKTREE, baseBranch = "main", includeUncommitted = true))
        }
        val snapshot = TestTours.pizzaTour().let {
            it.copy(scope = Scope(ScopeType.SNAPSHOT, "def", Scope.WORKTREE, parentTourId = "2026-11-18T1402-pizza-order"))
        }
        assertEquals(emptyList<ValidationError>(), validator.validate(branch))
        assertEquals(emptyList<ValidationError>(), validator.validate(snapshot))
    }
}
