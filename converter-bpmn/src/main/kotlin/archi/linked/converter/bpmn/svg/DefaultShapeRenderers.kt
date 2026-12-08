package archi.linked.converter.bpmn.svg

import org.camunda.bpm.model.bpmn.instance.*

/**
 * Builds the default [ShapeRendererRegistry] with proper BPMN notation.
 * All task icons are inline SVG in a normalised 0–16 coordinate space,
 * identical to what can be supplied via shape-config.yml.
 */
fun defaultShapeRendererRegistry(): ShapeRendererRegistry {
    val b = ShapeRendererRegistry.Builder()

    // ── Events ────────────────────────────────────────────────────────────────

    b.register(StartEvent::class, ShapeRenderer { svg, x, y, w, h, elem ->
        val cx = x + w / 2; val cy = y + h / 2; val r = w / 2
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="#fff" stroke="#52b415" stroke-width="2"/>""")
        renderEventMarker(svg, cx, cy, r, (elem as? StartEvent)?.eventDefinitions?.firstOrNull())
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(EndEvent::class, ShapeRenderer { svg, x, y, w, h, elem ->
        val cx = x + w / 2; val cy = y + h / 2; val r = w / 2
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="#fff" stroke="#cc0000" stroke-width="4"/>""")
        renderEventMarker(svg, cx, cy, r, (elem as? EndEvent)?.eventDefinitions?.firstOrNull(), filled = true)
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(IntermediateCatchEvent::class, ShapeRenderer { svg, x, y, w, h, elem ->
        val cx = x + w / 2; val cy = y + h / 2; val r = w / 2
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="#fff" stroke="#555" stroke-width="1.5"/>""")
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="${r - 3}" fill="none" stroke="#555" stroke-width="1.5"/>""")
        renderEventMarker(svg, cx, cy, r - 3, (elem as? CatchEvent)?.eventDefinitions?.firstOrNull())
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(IntermediateThrowEvent::class, ShapeRenderer { svg, x, y, w, h, elem ->
        val cx = x + w / 2; val cy = y + h / 2; val r = w / 2
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="#fff" stroke="#555" stroke-width="1.5"/>""")
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="${r - 3}" fill="none" stroke="#555" stroke-width="1.5"/>""")
        renderEventMarker(svg, cx, cy, r - 3, (elem as? ThrowEvent)?.eventDefinitions?.firstOrNull(), filled = true)
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    // ── Gateways ──────────────────────────────────────────────────────────────

    b.register(ExclusiveGateway::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderDiamond(svg, x, y, w, h, "#ffffcc")
        val cx = x + w / 2; val cy = y + h / 2; val s = w * 0.22
        svg.appendLine("""<line x1="${cx-s}" y1="${cy-s}" x2="${cx+s}" y2="${cy+s}" stroke="#333" stroke-width="3"/>""")
        svg.appendLine("""<line x1="${cx+s}" y1="${cy-s}" x2="${cx-s}" y2="${cy+s}" stroke="#333" stroke-width="3"/>""")
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(ParallelGateway::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderDiamond(svg, x, y, w, h, "#ffffcc")
        val cx = x + w / 2; val cy = y + h / 2; val s = w * 0.22
        svg.appendLine("""<line x1="$cx" y1="${cy-s}" x2="$cx" y2="${cy+s}" stroke="#333" stroke-width="3"/>""")
        svg.appendLine("""<line x1="${cx-s}" y1="$cy" x2="${cx+s}" y2="$cy" stroke="#333" stroke-width="3"/>""")
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(InclusiveGateway::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderDiamond(svg, x, y, w, h, "#ffffcc")
        val cx = x + w / 2; val cy = y + h / 2; val r = w * 0.18
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="none" stroke="#333" stroke-width="2.5"/>""")
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(ComplexGateway::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderDiamond(svg, x, y, w, h, "#ffffcc")
        val cx = x + w / 2; val cy = y + h / 2; val s = w * 0.22
        for (angle in listOf(0.0, 60.0, 120.0)) {
            val rad = Math.toRadians(angle)
            val dx = s * Math.cos(rad); val dy = s * Math.sin(rad)
            svg.appendLine("""<line x1="${cx-dx}" y1="${cy-dy}" x2="${cx+dx}" y2="${cy+dy}" stroke="#333" stroke-width="2.5"/>""")
        }
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    b.register(EventBasedGateway::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderDiamond(svg, x, y, w, h, "#ffffcc")
        val cx = x + w / 2; val cy = y + h / 2; val r = w * 0.18
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="$r" fill="none" stroke="#333" stroke-width="1.5"/>""")
        svg.appendLine("""<circle cx="$cx" cy="$cy" r="${r * 0.55}" fill="none" stroke="#333" stroke-width="1.5"/>""")
        renderExternalLabel(svg, (elem as? FlowElement)?.name, cx, y + h)
    })

    // ── Tasks ─────────────────────────────────────────────────────────────────

    b.register(UserTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // person: head + shoulders arc
            """<circle cx="8" cy="5" r="3.5" fill="none" stroke="#555" stroke-width="1.2"/>""" +
            """<path d="M1 15 Q8 9 15 15" fill="none" stroke="#555" stroke-width="1.2"/>""")
    })

    b.register(ServiceTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // gear: two overlapping circles with a centre hole
            """<circle cx="8" cy="8" r="6" fill="none" stroke="#555" stroke-width="3.5"/>""" +
            """<circle cx="8" cy="8" r="6" fill="none" stroke="#ddeeff" stroke-width="2" stroke-dasharray="3.5 2.5"/>""" +
            """<circle cx="8" cy="8" r="2.5" fill="#ddeeff" stroke="#555" stroke-width="1.2"/>""")
    })

    b.register(ManualTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // hand outline
            """<path d="M4 14 L4 6 L6 6 L6 4 L8 4 L8 6 L10 5 L10 7 L12 6 L12 9 L13 9 L13 12 L11 14 Z" fill="none" stroke="#555" stroke-width="1.2"/>""")
    })

    b.register(ScriptTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // scroll with lines
            """<rect x="3" y="2" width="10" height="12" rx="1" fill="none" stroke="#555" stroke-width="1.2"/>""" +
            """<line x1="5" y1="5.5" x2="11" y2="5.5" stroke="#555" stroke-width="1"/>""" +
            """<line x1="5" y1="8" x2="11" y2="8" stroke="#555" stroke-width="1"/>""" +
            """<line x1="5" y1="10.5" x2="9" y2="10.5" stroke="#555" stroke-width="1"/>""")
    })

    b.register(SendTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // filled envelope
            """<rect x="2" y="4" width="12" height="8" fill="#555" stroke="#555" stroke-width="1"/>""")
    })

    b.register(ReceiveTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // open envelope
            """<rect x="2" y="4" width="12" height="8" fill="none" stroke="#555" stroke-width="1.2"/>""" +
            """<polyline points="2,4 8,10 14,4" fill="none" stroke="#555" stroke-width="1.2"/>""")
    })

    b.register(BusinessRuleTask::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name,
            // table grid
            """<rect x="2" y="3" width="12" height="10" fill="none" stroke="#555" stroke-width="1.2"/>""" +
            """<line x1="2" y1="7" x2="14" y2="7" stroke="#555" stroke-width="1"/>""" +
            """<line x1="7" y1="3" x2="7" y2="13" stroke="#555" stroke-width="1"/>""")
    })

    b.register(CallActivity::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name, strokeWidth = 4.0)
    })

    b.register(Task::class, ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name)
    })

    b.register(SubProcess::class, ShapeRenderer { svg, x, y, w, h, elem ->
        svg.appendLine("""<rect x="$x" y="$y" width="$w" height="$h" rx="3" fill="#f0f0f0" stroke="#333" stroke-width="1.5"/>""")
        val cx = x + w / 2; val by = y + h - 10.0
        svg.appendLine("""<rect x="${cx-7}" y="${by-7}" width="14" height="14" fill="#fff" stroke="#333" stroke-width="1"/>""")
        svg.appendLine("""<line x1="$cx" y1="${by-4}" x2="$cx" y2="${by+4}" stroke="#333" stroke-width="1.5"/>""")
        svg.appendLine("""<line x1="${cx-4}" y1="$by" x2="${cx+4}" y2="$by" stroke="#333" stroke-width="1.5"/>""")
        renderInlineLabel(svg, (elem as? FlowElement)?.name, x, y, w, h)
    })

    b.fallback(ShapeRenderer { svg, x, y, w, h, elem ->
        renderTaskBox(svg, x, y, w, h, (elem as? FlowElement)?.name)
    })

    return b.build()
}

// ── Shared helpers ────────────────────────────────────────────────────────────

internal fun renderDiamond(svg: StringBuilder, x: Double, y: Double, w: Double, h: Double, fill: String) {
    val cx = x + w / 2; val cy = y + h / 2
    svg.appendLine("""<polygon points="$cx,$y ${x+w},$cy $cx,${y+h} $x,$cy" fill="$fill" stroke="#333" stroke-width="1.5"/>""")
}

internal fun renderTaskBox(
    svg: StringBuilder, x: Double, y: Double, w: Double, h: Double,
    name: String?, iconSvg: String? = null, strokeWidth: Double = 1.5
) {
    svg.appendLine("""<rect x="$x" y="$y" width="$w" height="$h" rx="3" fill="#ddeeff" stroke="#333" stroke-width="$strokeWidth"/>""")
    if (iconSvg != null) {
        svg.appendLine("""<g transform="translate(${x + 4},${y + 4})">""")
        svg.appendLine(iconSvg)
        svg.appendLine("</g>")
    }
    renderInlineLabel(svg, name, x, y, w, h)
}

internal fun renderInlineLabel(svg: StringBuilder, name: String?, x: Double, y: Double, w: Double, h: Double) {
    name?.takeIf { it.isNotBlank() } ?: return
    val lines = wrapText(escapeXml(name), w - 14)
    val lineH = 12.0
    val totalH = lines.size * lineH
    val availH = h - 22
    var ty = y + (availH - totalH) / 2 + lineH + 20
    for (line in lines) {
        svg.appendLine("""<text x="${x + w / 2}" y="$ty" font-family="Arial,sans-serif" font-size="11" text-anchor="middle" fill="#333">$line</text>""")
        ty += lineH
    }
}

internal fun renderExternalLabel(svg: StringBuilder, name: String?, cx: Double, baseY: Double) {
    name?.takeIf { it.isNotBlank() } ?: return
    val lines = wrapText(escapeXml(name), 80.0)
    var ty = baseY + 13
    for (line in lines) {
        svg.appendLine("""<text x="$cx" y="$ty" font-family="Arial,sans-serif" font-size="10" text-anchor="middle" fill="#333">$line</text>""")
        ty += 12
    }
}

internal fun renderEventMarker(
    svg: StringBuilder, cx: Double, cy: Double, r: Double,
    def: EventDefinition?, filled: Boolean = false
) {
    val fill = if (filled) "#555" else "none"
    val s = r * 0.55
    when (def) {
        is MessageEventDefinition -> {
            val ex = cx - s; val ey = cy - s * 0.7; val ew = s * 2; val eh = s * 1.4
            svg.appendLine("""<rect x="$ex" y="$ey" width="$ew" height="$eh" fill="$fill" stroke="#555" stroke-width="1.5"/>""")
            if (!filled) svg.appendLine("""<polyline points="$ex,$ey $cx,$cy ${ex+ew},$ey" fill="none" stroke="#555" stroke-width="1.5"/>""")
        }
        is TimerEventDefinition -> {
            svg.appendLine("""<circle cx="$cx" cy="$cy" r="$s" fill="none" stroke="#555" stroke-width="1.5"/>""")
            svg.appendLine("""<line x1="$cx" y1="${cy-s+2}" x2="$cx" y2="$cy" stroke="#555" stroke-width="1.5"/>""")
            svg.appendLine("""<line x1="$cx" y1="$cy" x2="${cx+s*0.5}" y2="${cy+s*0.4}" stroke="#555" stroke-width="1.5"/>""")
        }
        is ErrorEventDefinition ->
            svg.appendLine("""<polyline points="${cx-s*0.3},${cy-s} ${cx+s*0.1},$cy ${cx-s*0.1},$cy ${cx+s*0.3},${cy+s}" fill="$fill" stroke="#555" stroke-width="1.5"/>""")
        is SignalEventDefinition ->
            svg.appendLine("""<polygon points="$cx,${cy-s} ${cx+s},${cy+s} ${cx-s},${cy+s}" fill="$fill" stroke="#555" stroke-width="1.5"/>""")
        is TerminateEventDefinition ->
            svg.appendLine("""<circle cx="$cx" cy="$cy" r="${s*0.75}" fill="#cc0000" stroke="none"/>""")
        is EscalationEventDefinition ->
            svg.appendLine("""<polygon points="$cx,${cy-s} ${cx+s*0.5},${cy+s} $cx,${cy+s*0.2} ${cx-s*0.5},${cy+s}" fill="$fill" stroke="#555" stroke-width="1.5"/>""")
        is CompensateEventDefinition -> {
            svg.appendLine("""<polygon points="$cx,$cy ${cx-s},${cy-s*0.7} ${cx-s},${cy+s*0.7}" fill="$fill" stroke="#555" stroke-width="1.5"/>""")
            svg.appendLine("""<polygon points="${cx+s*0.1},$cy ${cx-s*0.9},${cy-s*0.7} ${cx-s*0.9},${cy+s*0.7}" fill="$fill" stroke="#555" stroke-width="1.5"/>""")
        }
        else -> {}
    }
}

internal fun wrapText(text: String, maxWidth: Double): List<String> {
    val words = text.split(" ")
    val lines = mutableListOf<String>()
    var current = ""
    for (word in words) {
        val candidate = if (current.isEmpty()) word else "$current $word"
        if (candidate.length * 6.5 <= maxWidth) current = candidate
        else { if (current.isNotEmpty()) lines += current; current = word }
    }
    if (current.isNotEmpty()) lines += current
    return lines.ifEmpty { listOf(text) }
}

internal fun escapeXml(text: String) = text
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;").replace("'", "&#39;")
