package com.autonion.automationcompanion.features.flow_automation.engine

import com.autonion.automationcompanion.features.flow_automation.model.TargetWatch

/** One instance per visit to a watch node. Only verified misses count towards rearming. */
internal class AppearanceGate(private val rule: TargetWatch) {
    init {
        require(rule.limit >= 0)
        require(rule.mode != TargetWatch.Mode.WHILE_VISIBLE || rule.intervalSeconds in 1..86400)
    }

    private var taps = 0
    private var seen = false
    private var misses = 0
    private var nextTap = 0L
    var complete = false
        private set

    fun interrupted() { misses = 0 }

    fun mayTap(now: Long) = !complete && when (rule.mode) {
        TargetWatch.Mode.DISAPPEAR -> false
        TargetWatch.Mode.WHILE_VISIBLE -> now >= nextTap
        else -> !seen
    }

    fun observe(visible: Boolean) {
        if (visible) {
            misses = 0
            if (rule.mode == TargetWatch.Mode.DISAPPEAR) seen = true
        } else if (seen && ++misses >= 2) {
            if (rule.mode == TargetWatch.Mode.DISAPPEAR) complete = true
            seen = false
            misses = 0
        }
    }

    fun tapped(now: Long) {
        seen = true
        misses = 0
        taps++
        nextTap = now + rule.intervalSeconds * 1000L
        complete = rule.mode == TargetWatch.Mode.FIRST || rule.limit > 0 && taps >= rule.limit
    }
}
