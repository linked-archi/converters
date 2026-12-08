package archi.linked.converter.plantuml

import archi.linked.converter.core.extension.AnnotationSubjects
import org.eclipse.rdf4j.model.IRI

/**
 * The names a PlantUML element may be annotated by, indexed for lookup.
 *
 * PlantUML gives an element up to three, and an author may reasonably use any of them:
 *
 * | | `class "Payment Gateway" as PayGw` |
 * |---|---|
 * | display name | `Payment Gateway` |
 * | source code | `PayGw` |
 * | minted id | `Payment_Gateway` (a slug of the display name) |
 *
 * The converter mints IRIs from the id, so only that one appears in the graph — but it is the least
 * likely of the three for an author to write, since it is derived rather than authored. All three
 * resolve, and an ambiguous name is refused rather than guessed at; the resolution rules themselves
 * are [AnnotationSubjects]'s, shared with every other converter whose annotations refer to an
 * element by name.
 *
 * @param iriFor the IRI minted for an element id
 */
internal fun pumlAnnotationSubjects(
    elements: List<PumlElement>,
    iriFor: (String) -> IRI,
): AnnotationSubjects = AnnotationSubjects.of(
    elements.map { element ->
        iriFor(element.id) to listOfNotNull(element.id, element.code, element.name)
    }
)
