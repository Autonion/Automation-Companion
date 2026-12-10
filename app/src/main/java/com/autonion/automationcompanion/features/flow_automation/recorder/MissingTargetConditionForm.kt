package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.*
import com.autonion.automationcompanion.features.flow_automation.model.MissingTargetAction
import com.autonion.automationcompanion.features.flow_automation.model.MissingTargetCondition

/** Shared by the recorder overlay and the saved node editor. No keyboard covers the target. */
internal class MissingTargetConditionForm(context: Context, initial: MissingTargetCondition?, color: Int) : LinearLayout(context) {
    var condition = initial ?: MissingTargetCondition(MissingTargetAction.SWIPE_UP)
        private set

    init {
        orientation = VERTICAL
        val actions = RadioGroup(context)
        fun choice(action: MissingTargetAction, title: String) {
            val radio = RadioButton(context).apply {
                id = View.generateViewId()
                text = title
                setTextColor(color)
                setOnClickListener { condition = condition.copy(action = action) }
            }
            actions.addView(radio)
            if (condition.action == action) actions.check(radio.id)
        }
        choice(MissingTargetAction.SWIPE_UP, "Swipe up and check again")
        choice(MissingTargetAction.WAIT, "Wait 1 second and check again")
        addView(actions)
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val count = TextView(context).apply { setTextColor(color); gravity = Gravity.CENTER }
        val less = Button(context).apply { text = "−"; contentDescription = "Decrease attempts" }
        val more = Button(context).apply { text = "+"; contentDescription = "Increase attempts" }
        fun update(value: Int) {
            condition = condition.copy(attempts = value)
            count.text = "Up to $value ${if (value == 1) "attempt" else "attempts"}"
            less.isEnabled = value > 1
            more.isEnabled = value < MissingTargetCondition.MAX_ATTEMPTS
        }
        less.setOnClickListener { update(condition.attempts - 1) }
        more.setOnClickListener { update(condition.attempts + 1) }
        row.addView(less, LayoutParams(0, -2, 1f))
        row.addView(count, LayoutParams(0, -2, 2f))
        row.addView(more, LayoutParams(0, -2, 1f))
        addView(row)
        update(condition.attempts)
    }
}
