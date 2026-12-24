package app.taiyoshi.domain.creator.generate

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.validate.IssueSeverity
import app.taiyoshi.domain.creator.validate.ProjectValidator
import app.taiyoshi.domain.creator.validate.ValidationIssue
import app.taiyoshi.domain.creator.validate.ValidationReport

/**
 * Generation pipeline: **validate → IR → ecosystem adapter → files**.
 *
 * Nothing is generated unless [ValidationReport.isBuildReady] holds, so
 * a project with missing mandatory fields can never produce output that
 * pretends to be complete. Adapter failures surface as report errors —
 * never as partial file trees.
 */
class ProjectGenerator(
    private val adapter: EcosystemAdapter = TachiyomiAdapter(),
) {

    data class GenerationResult(
        val report: ValidationReport,
        val files: Map<String, String>,
    ) {
        val success: Boolean get() = report.isBuildReady && files.isNotEmpty()
    }

    fun generate(project: CreatorProject): GenerationResult {
        val baseReport = ProjectValidator.validate(project)
        if (!baseReport.isBuildReady) {
            return GenerationResult(baseReport, emptyMap())
        }

        val ir = when (val irResult = adapter.toIr(project)) {
            is TaiyoshiResult.Error -> {
                val issue = ValidationIssue(
                    severity = IssueSeverity.ERROR,
                    field = "generation",
                    message = irResult.failure.message,
                )
                return GenerationResult(
                    ValidationReport(baseReport.issues + issue, mandatoryPresent = false),
                    emptyMap(),
                )
            }
            is TaiyoshiResult.Success -> irResult.value
        }

        val files = try {
            adapter.generate(ir)
        } catch (e: Exception) {
            val issue = ValidationIssue(
                severity = IssueSeverity.ERROR,
                field = "generation",
                message = "File generation failed: ${e.message ?: e::class.simpleName}",
            )
            return GenerationResult(
                ValidationReport(baseReport.issues + issue, mandatoryPresent = false),
                emptyMap(),
            )
        }

        if (files.isEmpty()) {
            val issue = ValidationIssue(
                severity = IssueSeverity.ERROR,
                field = "generation",
                message = "Adapter produced no files",
            )
            return GenerationResult(
                ValidationReport(baseReport.issues + issue, mandatoryPresent = false),
                emptyMap(),
            )
        }
        return GenerationResult(baseReport, files)
    }
}
