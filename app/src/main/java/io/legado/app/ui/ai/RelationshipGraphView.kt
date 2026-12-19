package io.legado.app.ui.ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import io.legado.app.R
import io.legado.app.ai.AiMemoryCharacter
import io.legado.app.ai.AiMemoryRelationship
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.utils.dpToPx
import io.legado.app.utils.spToPx
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class RelationshipGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var characters: List<AiMemoryCharacter> = emptyList()
    private var relationships: List<AiMemoryRelationship> = emptyList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        color = Color.WHITE
    }
    private val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
    }
    private val nodeColors = intArrayOf(
        0xFF4F7CAC.toInt(),
        0xFF4C956C.toInt(),
        0xFFB76E45.toInt(),
        0xFF7A5EA7.toInt(),
        0xFF3C8C8C.toInt(),
        0xFFA5556A.toInt(),
        0xFF6B7D3A.toInt(),
        0xFF8A5C3D.toInt()
    )

    fun setData(
        characters: List<AiMemoryCharacter>,
        relationships: List<AiMemoryRelationship>
    ) {
        this.characters = characters
        this.relationships = relationships
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val validRelationships = relationships.filter { relation ->
            relation.from.isNotBlank() && relation.to.isNotBlank() &&
                relation.from != relation.to
        }
        if (characters.isEmpty() || validRelationships.isEmpty()) {
            drawEmptyState(canvas)
            return
        }

        val degree = HashMap<String, Int>()
        validRelationships.forEach { relation ->
            degree[relation.from] = (degree[relation.from] ?: 0) + 1
            degree[relation.to] = (degree[relation.to] ?: 0) + 1
        }
        val selected = characters
            .filter { degree.containsKey(it.name) }
            .sortedWith(
                compareByDescending<AiMemoryCharacter> { degree[it.name] ?: 0 }
                    .thenByDescending { it.lastChapter }
            )
            .take(MAX_NODES)
        if (selected.isEmpty()) {
            drawEmptyState(canvas)
            return
        }

        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0f || height <= 0f) return
        val centerX = width / 2f
        val centerY = height / 2f
        val nodeRadius = (min(width, height) * 0.09f).coerceIn(24.dpToPx().toFloat(), 42.dpToPx().toFloat())
        val ringRadius = (min(width, height) / 2f - nodeRadius - 12.dpToPx()).coerceAtLeast(0f)
        val positions = HashMap<String, Pair<Float, Float>>()

        if (selected.size == 1) {
            positions[selected[0].name] = centerX to centerY
        } else {
            selected.forEachIndexed { index, character ->
                val angle = -Math.PI / 2.0 + 2.0 * Math.PI * index / selected.size
                positions[character.name] = (centerX + cos(angle) * ringRadius).toFloat() to
                    (centerY + sin(angle) * ringRadius).toFloat()
            }
        }

        val textColor = context.primaryTextColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f.dpToPx()
        paint.color = Color.argb(90, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
        val seenPairs = HashSet<String>()
        validRelationships.forEach { relation ->
            val from = positions[relation.from] ?: return@forEach
            val to = positions[relation.to] ?: return@forEach
            val pairKey = if (relation.from <= relation.to) {
                relation.from + "\u0000" + relation.to
            } else {
                relation.to + "\u0000" + relation.from
            }
            if (!seenPairs.add(pairKey)) return@forEach
            val dx = to.first - from.first
            val dy = to.second - from.second
            val length = hypot(dx, dy)
            if (length <= 0f) return@forEach
            val startX = from.first + dx / length * nodeRadius
            val startY = from.second + dy / length * nodeRadius
            val endX = to.first - dx / length * nodeRadius
            val endY = to.second - dy / length * nodeRadius
            canvas.drawLine(startX, startY, endX, endY, paint)
        }

        labelPaint.textSize = 12.spToPx().toFloat()
        selected.forEachIndexed { index, character ->
            val position = positions[character.name] ?: return@forEachIndexed
            paint.style = Paint.Style.FILL
            paint.color = nodeColors[index % nodeColors.size]
            canvas.drawCircle(position.first, position.second, nodeRadius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.dpToPx().toFloat()
            paint.color = Color.argb(160, 255, 255, 255)
            canvas.drawCircle(position.first, position.second, nodeRadius - 1.dpToPx(), paint)

            val rawLabel = character.name.trim().ifBlank { "?" }
            val label = if (rawLabel.length > 5) rawLabel.take(4) + "…" else rawLabel
            labelPaint.textSize = if (label.length > 3) 10.spToPx().toFloat() else 12.spToPx().toFloat()
            val metrics = labelPaint.fontMetrics
            val baseline = position.second - (metrics.ascent + metrics.descent) / 2f
            canvas.drawText(label, position.first, baseline, labelPaint)
        }
    }

    @Suppress("DEPRECATION")
    private fun drawEmptyState(canvas: Canvas) {
        val padding = 16.dpToPx()
        val text = context.getString(R.string.ai_graph_empty)
        emptyPaint.color = context.primaryTextColor
        emptyPaint.textSize = 14.spToPx().toFloat()
        val layoutWidth = (width - padding * 2).coerceAtLeast(1)
        val layout = StaticLayout(
            text,
            emptyPaint,
            layoutWidth,
            Layout.Alignment.ALIGN_CENTER,
            1f,
            1.15f,
            false
        )
        canvas.save()
        canvas.translate(padding.toFloat(), ((height - layout.height) / 2f).coerceAtLeast(0f))
        layout.draw(canvas)
        canvas.restore()
    }

    companion object {
        private const val MAX_NODES = 10
    }
}
