package kotlet.selector

import jakarta.servlet.http.HttpServletRequest

/**
 * Selector is an interface that defines a method for evaluating a request against a specific path segment.
 */
internal interface Selector {

    fun evaluate(request: HttpServletRequest, pathSegments: List<String>, segmentIndex: Int): EvaluationResult

}

/**
 * EvaluationResult is a sealed class that represents the result of evaluating a request against a path segment.
 * It can be either a success or a failure.
 *
 * Do not reference subtypes from a companion object of this type: such a cycle between static initializers
 * can deadlock concurrent first requests. Constants must live in the subtype itself.
 */
internal sealed interface EvaluationResult {

    data class Success(
        val segmentIncrement: Int, val parameters: Map<String, String> = emptyMap()
    ) : EvaluationResult {
        companion object {
            // Useful constants to avoid excessive allocation
            val WithZeroIncrement = Success(segmentIncrement = 0)
            val WithOneIncrement = Success(segmentIncrement = 1)
        }
    }

    data object Failure : EvaluationResult

}
