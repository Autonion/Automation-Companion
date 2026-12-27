package com.autonion.automationcompanion.features.omni_chatbot.companion

import com.autonion.automationcompanion.R.drawable
import com.autonion.automationcompanion.ui.AutomationRoutes

/** Offline walkthroughs. Related topics can be shared between features. */
object WalkthroughRegistry {
    /**
     * Aliases so LLM-generated IDs always resolve to the canonical key.
     * E.g. the LLM might emit "screen_understanding" but our key is "screen_ml".
     */
    private val aliases: Map<String, String> = mapOf(
        "screen_understanding"  to "screen_ml",
        "screen_context"        to "screen_ml",
        "ui_recognition_ai"     to "screen_ml",
        "image_checker"         to "visual_trigger",
        "vision_trigger"        to "visual_trigger",
        "cross_device_sync"     to "cross_device",
        "cross_device_automation" to "cross_device",
        "desktop_agent"         to "cross_device",
        "ai_agent"              to "semantic_automation",
        "assistant_recording"   to "semantic_automation",
        "assisted_recording"    to "semantic_automation",
        "record_with_assistance" to "semantic_automation",
        "gesture_playback"      to "gesture_recording",
        "automation_debugger"   to "debugger"
    )
    /**
     * Retrieve a walkthrough script by its feature ID.
     * Normalises the ID via [aliases] first, so slight LLM variations still resolve.
     */
    fun getScript(featureId: String): WalkthroughScript? {
        val id = featureId.trim().lowercase()
        return scripts[aliases[id] ?: id]
    }

    private val gesture = GuideTopic(
        "Open Clock with a tap", listOf(
            WalkthroughStep("Create a preset",
                "Tap New preset to save a sequence of gestures.",
                drawable.guide_gesture_new, GuideFocus(180, 487, 208, 56, 1.15f)),
            WalkthroughStep("Name it Open Clock",
                "Enter Open Clock and tap Create. Allow the floating toolbar if Android asks.",
                drawable.guide_gesture_name, GuideFocus(180, 326, 292, 62, 1.03f)),
            WalkthroughStep("Open the marker tools",
                "Find Add on the floating toolbar. Open your app drawer, then tap Add.",
                drawable.guide_gesture_add, GuideFocus(314, 165, 70, 67, 1.33f)),
            WalkthroughStep("Place a tap",
                "Choose Tap and drag marker 1 onto Clock. To add more markers, keep the tools open.",
                drawable.guide_gesture_clock, GuideFocus(313, 191, 66, 62, 1.43f)),
            WalkthroughStep("Hold the marker",
                "Long-press marker 1 over Clock until the timing editor opens.",
                drawable.guide_gesture_clock, GuideFocus(52, 345, 56, 56, 1.68f)),
            WalkthroughStep("Set the delay",
                "Set Wait after tap to 2 seconds and 500 ms, then tap Apply. This pauses for 2.5 seconds after the tap.",
                drawable.guide_gesture_delay, GuideFocus(180, 353, 284, 54, 1.06f)),
            WalkthroughStep("Finish placing markers",
                "Tap Done to return to the main toolbar. You can drag a marker again before saving.",
                drawable.guide_gesture_clock, GuideFocus(313, 408, 68, 61, 1.55f)),
            WalkthroughStep("Save the preset",
                "Tap the disk icon on the toolbar to save your markers and timing.",
                drawable.guide_gesture_play, GuideFocus(323, 377, 47, 51, 1.62f)),
            WalkthroughStep("Replay from the same screen",
                "Keep Clock under the marker. Tap Play on the toolbar to replay the saved tap.",
                drawable.guide_gesture_play, GuideFocus(323, 285, 47, 52, 1.48f)),
            WalkthroughStep("Check that Clock opens",
                "You should see Clock. If a different app opens, return to the app drawer and move the marker.",
                drawable.guide_gesture_result, GuideFocus(84, 54, 138, 46, 1.27f))
        )
    )

    private val ui = GuideTopic(
        "Find the Stopwatch tab", listOf(
            WalkthroughStep("Create an automation",
                "Choose Add automation. You’ll find a control in Clock by its label.",
                drawable.guide_ui_start, GuideFocus(180, 488, 206, 54, 1.12f)),
            WalkthroughStep("Name the shortcut",
                "Enter Open Stopwatch, then tap Create.",
                drawable.guide_ui_name, GuideFocus(180, 326, 290, 62)),
            WalkthroughStep("Review screen access",
                "Read the capture notice. Continue only when you’re ready to share the screen with Autonion.",
                drawable.guide_ui_notice, GuideFocus(235, 468, 114, 51)),
            WalkthroughStep("Capture Clock",
                "Open Clock with its bottom tabs visible. Move the toolbar clear of them, then tap Capture screen.",
                drawable.guide_ui_capture, GuideFocus(171, 616, 162, 50, 1.14f)),
            WalkthroughStep("Pick Stopwatch",
                "Keep Elements selected. Tap the outlined Stopwatch tab in the preview. Pinch to zoom if needed.",
                drawable.guide_ui_target, GuideFocus(221, 416, 49, 43, 1.48f)),
            WalkthroughStep("Check the action",
                "Look for Stopwatch and Tap in the selection. Tap the sliders to change the action.",
                drawable.guide_ui_target, GuideFocus(180, 546, 302, 57, 1.02f)),
            WalkthroughStep("Save the target",
                "Tap Save target to add this control to your automation.",
                drawable.guide_ui_target, GuideFocus(222, 607, 245, 54, 1.04f)),
            WalkthroughStep("Save the automation",
                "Tap Save on the floating toolbar, then close it with the ×.",
                drawable.guide_ui_save, GuideFocus(224, 308, 83, 55, 1.19f)),
            WalkthroughStep("Run Open Stopwatch",
                "Tap Play beside Open Stopwatch. Bring Clock into view with the Stopwatch tab visible.",
                drawable.guide_ui_run, GuideFocus(278, 121, 44, 44, 1.35f)),
            WalkthroughStep("Check the selected tab",
                "The Stopwatch screen should open. If Clock stayed on the first tab, check your saved label.",
                drawable.guide_ui_result, GuideFocus(251, 624, 78, 62, 1.05f))
        )
    )

    private val image = GuideTopic(
        "Match the + in World Clock", listOf(
            WalkthroughStep("Add a visual trigger",
                "Tap Add visual trigger. This example uses the shape of the + button in Clock.",
                drawable.guide_visual_start, GuideFocus(180, 486, 208, 56, 1.12f)),
            WalkthroughStep("Name the trigger",
                "Enter Add a city and continue.",
                drawable.guide_visual_name, GuideFocus(180, 326, 254, 65)),
            WalkthroughStep("Review screen capture",
                "Read what Autonion will capture. Tap Continue when you’re ready.",
                drawable.guide_visual_notice, GuideFocus(235, 468, 114, 51)),
            WalkthroughStep("Choose what to share",
                "Review Android’s sharing prompt and choose what to share. Keep private content out of view.",
                drawable.guide_visual_share, GuideFocus(178, 316, 310, 76, 1.06f)),
            WalkthroughStep("Capture the button",
                "Open World Clock. Leave + visible at the bottom right and tap Capture image.",
                drawable.guide_visual_capture, GuideFocus(178, 239, 165, 54, 1.26f)),
            WalkthroughStep("Frame only the +",
                "Drag the crop handles close to the button. Leave the changing time and other controls outside.",
                drawable.guide_visual_target, GuideFocus(254, 376, 62, 64, 1.8f)),
            WalkthroughStep("Set the action to Tap",
                "Use Settings to check the action. Search area lets you limit where Autonion looks for the image.",
                drawable.guide_visual_target, GuideFocus(288, 544, 104, 59, 1.05f)),
            WalkthroughStep("Save the image",
                "Tap Save target, then finish the recording from the floating toolbar.",
                drawable.guide_visual_target, GuideFocus(221, 606, 238, 52, 1.04f)),
            WalkthroughStep("Run Add a city",
                "Tap Play beside Add a city. Approve screen sharing and return to World Clock.",
                drawable.guide_visual_run, GuideFocus(277, 193, 45, 45, 1.2f)),
            WalkthroughStep("Check the city search",
                "When the + is matched and tapped, the city search opens. No city is added until you choose one.",
                drawable.guide_visual_result, GuideFocus(114, 53, 164, 43, 1.24f))
        )
    )

    private val flow = GuideTopic(
        "Wait two seconds, then open Clock", listOf(
            WalkthroughStep("Start a new flow",
                "Tap New flow. The canvas opens with a Start node already in place.",
                drawable.guide_flow_new, GuideFocus(180, 486, 206, 55, 1.12f)),
            WalkthroughStep("Open the node list",
                "Tap Add node at the bottom of the canvas.",
                drawable.guide_flow_start, GuideFocus(189, 630, 108, 49, 1.26f)),
            WalkthroughStep("Find Delay",
                "Search for Delay and tap the matching node under Logic.",
                drawable.guide_flow_search, GuideFocus(181, 621, 326, 57)),
            WalkthroughStep("Wait two seconds",
                "Enter 2000 in Delay (ms), then tap Done. One second is 1000 milliseconds.",
                drawable.guide_flow_delay, GuideFocus(180, 417, 318, 68)),
            WalkthroughStep("Connect Start to Delay",
                "Drag the output below Start to the input on top of Delay. Check for a solid line between them.",
                drawable.guide_flow_connect, GuideFocus(180, 198, 44, 67, 1.46f)),
            WalkthroughStep("Add Launch app",
                "Open Add node again. Under Actions, choose Launch app.",
                drawable.guide_flow_app, GuideFocus(180, 352, 316, 50)),
            WalkthroughStep("Find Clock",
                "Open the target app list, search for Clock and tap the result.",
                drawable.guide_flow_chooser, GuideFocus(179, 256, 306, 59, 1.02f)),
            WalkthroughStep("Confirm the target",
                "Check that Clock is selected. Leave the launch delay as it is and tap Done.",
                drawable.guide_flow_clock, GuideFocus(180, 356, 305, 65)),
            WalkthroughStep("Connect the last node",
                "Drag from Delay to Launch app. Both connections should now form one path from Start.",
                drawable.guide_flow_graph, GuideFocus(180, 317, 45, 66, 1.24f)),
            WalkthroughStep("Name and save the flow",
                "Tap the title, enter Clock break and confirm. Use Save in the toolbar to keep the flow.",
                drawable.guide_flow_name, GuideFocus(182, 195, 258, 66)),
            WalkthroughStep("Run Clock break",
                "Tap Run. Clock should open after the two-second delay. Tap Stop to end a run early.",
                drawable.guide_flow_saved, GuideFocus(315, 631, 68, 50, 1.25f))
        )
    )

    private val trace = GuideTopic(
        "Show Trace how to open Timers", listOf(
            WalkthroughStep("Open Trace",
                "In Flow Builder, tap Record with Trace. Inside a flow, use the Trace face beside Add node.",
                drawable.guide_trace_open, GuideFocus(91, 628, 160, 54, 1.12f)),
            WalkthroughStep("Show the step on screen",
                "Choose Show me on screen. You can point to a control without writing a prompt.",
                drawable.guide_trace_start, GuideFocus(180, 504, 326, 79)),
            WalkthroughStep("Find the floating face",
                "Review any permission prompts. Open Clock and tap the small Trace face floating near the edge.",
                drawable.guide_trace_orb, GuideFocus(326, 610, 56, 58, 1.48f)),
            WalkthroughStep("Choose Point on screen",
                "Open the pointing tool. If the panel covers the target, move it out of the way.",
                drawable.guide_trace_point, GuideFocus(181, 563, 317, 56, 1.04f)),
            WalkthroughStep("Point to Timers",
                "Tap Timers at the bottom of Clock to show Trace which control to use.",
                drawable.guide_trace_timers, GuideFocus(183, 641, 60, 42, 1.48f)),
            WalkthroughStep("Confirm the action",
                "Check the target name at the top. If it says Timers, choose Tap once.",
                drawable.guide_trace_action, GuideFocus(181, 203, 319, 53)),
            WalkthroughStep("Choose a match method",
                "Choose Screen Understanding for Timers. If a visible label isn’t detected, use Text (OCR) to select its words. For a picture, choose Image Match.",
                drawable.guide_trace_method, GuideFocus(180, 174, 312, 60)),
            WalkthroughStep("Review the starting point",
                "Check the target and the action. Tap Review start to decide how playback should get to Clock.",
                drawable.guide_trace_confirm, GuideFocus(180, 224, 318, 54, 1.02f)),
            WalkthroughStep("Let the flow open Clock",
                "Choose Launch Clock · Save step so playback can open the app for you.",
                drawable.guide_trace_launch, GuideFocus(180, 200, 313, 54)),
            WalkthroughStep("Finish or add another step",
                "Choose Finish and review flow for this example. Add next step keeps Trace on screen for more actions.",
                drawable.guide_trace_next, GuideFocus(88, 226, 134, 63)),
            WalkthroughStep("Check both nodes",
                "Follow the line from Open Clock to Tap once · Timers. Name the flow, save it and tap Run.",
                drawable.guide_trace_result, GuideFocus(180, 206, 224, 198, 1.21f)),
            WalkthroughStep("Check the timer keypad",
                "Clock should open on Timers. No timer starts until you enter a duration and start it.",
                drawable.guide_trace_keypad, GuideFocus(176, 141, 284, 94, 1.05f))
        )
    )

    private val context = GuideTopic(
        "Show a reminder at 20% battery", listOf(
            WalkthroughStep("Choose Battery level",
                "In System Context, choose Battery level to start an automation when the charge changes.",
                drawable.guide_context_triggers, GuideFocus(262, 215, 158, 139, 1.13f)),
            WalkthroughStep("Add a battery rule",
                "Tap New Automation at the bottom of the screen.",
                drawable.guide_context_new, GuideFocus(270, 622, 158, 60, 1.25f)),
            WalkthroughStep("Set the threshold",
                "Move the slider to 20%. Choose At or Below so the rule applies as the battery drains.",
                drawable.guide_context_threshold, GuideFocus(97, 336, 153, 52, framingY = 247)),
            WalkthroughStep("Turn on Show Notification",
                "Find Show Notification under Sound & Notifications and switch it on. Allow notifications if asked.",
                drawable.guide_context_reminder, GuideFocus(188, 405, 308, 62)),
            WalkthroughStep("Write the reminder",
                "Use Charge for the title and Battery low for the message.",
                drawable.guide_context_message, GuideFocus(189, 536, 273, 145, 1.05f)),
            WalkthroughStep("Save your automation",
                "Scroll to the bottom and tap Save Automation.",
                drawable.guide_context_save, GuideFocus(180, 596, 338, 57)),
            WalkthroughStep("Check the switch",
                "Make sure the switch beside Battery 20% is on. Switch it off here to pause this rule.",
                drawable.guide_context_saved, GuideFocus(311, 115, 60, 47, 1.12f)),
            WalkthroughStep("Look for the notification",
                "At the threshold, look for Charge with your Battery low message in the notification shade.",
                drawable.guide_context_notification, GuideFocus(180, 155, 318, 59))
        )
    )

    private val debug = GuideTopic(
        "Check the last Clock flow run", listOf(
            WalkthroughStep("Run a flow first",
                "Open a saved flow such as Clock break. Tap Run and wait for it to finish.",
                drawable.guide_flow_saved, GuideFocus(315, 631, 73, 49, 1.22f)),
            WalkthroughStep("Find the feature",
                "Open Debugger and tap Flow Builder. Each row groups events for one feature.",
                drawable.guide_debug_features, GuideFocus(180, 343, 318, 50)),
            WalkthroughStep("Read the run in order",
                "The newest event is at the top. Find Flow Started and read upward through the nodes.",
                drawable.guide_debug_events, GuideFocus(179, 404, 317, 47)),
            WalkthroughStep("Check which step ran",
                "Look for App Launched between the node events. Tap an event to see its details.",
                drawable.guide_debug_events, GuideFocus(179, 224, 317, 47)),
            WalkthroughStep("Confirm the result",
                "Select Success, then expand Flow Completed. Check the time to make sure this is your latest run.",
                drawable.guide_debug_details, GuideFocus(178, 161, 319, 94)),
            WalkthroughStep("If the flow stopped early",
                "Tap Error and expand the first failure for that run. Check the affected node, correct it and run again.",
                drawable.guide_debug_events, GuideFocus(178, 92, 64, 42, 1.25f))
        )
    )

    private val cross = GuideTopic(
        "Pair your phone and computer", listOf(
            WalkthroughStep("Get the Desktop Agent",
                "In Devices, tap Install the Desktop Agent. Install the Agent on your computer.",
                drawable.guide_desktop_start, GuideFocus(180, 480, 316, 70)),
            WalkthroughStep("Check the Agent is online",
                "Open the Agent on your PC. Look for Online on the dashboard. Put both devices on the same Wi-Fi.",
                drawable.guide_desktop_online, GuideFocus(77, 470, 95, 171), GuideDevice.Desktop),
            WalkthroughStep("Turn on Cross-Device Sync",
                "On the phone, open Devices and turn on Cross-Device Sync.",
                drawable.guide_desktop_start, GuideFocus(312, 171, 57, 45, 1.15f)),
            WalkthroughStep("Choose your computer",
                "Tap Choose desktop and select your PC in Android’s picker. Keep the Agent open.",
                drawable.guide_desktop_pair, GuideFocus(295, 306, 112, 45, 1.06f)),
            WalkthroughStep("Find the security code",
                "Find the longer code below the blue PIN in the Agent. Compare it with the code on your phone.",
                drawable.guide_desktop_code, GuideFocus(180, 463, 157, 44, 1.14f, framingY = 382), GuideDevice.DesktopDemo),
            WalkthroughStep("Compare both codes",
                "Check every group against the PC. Tick The codes match only if they agree. Otherwise, tap Cancel.",
                drawable.guide_desktop_compare, GuideFocus(180, 460, 240, 66, 1.23f), GuideDevice.PhoneDemo),
            WalkthroughStep("Enter the six-digit PIN",
                "Type the blue PIN from your PC. The last digit submits it. The number shown here is only an example.",
                drawable.guide_desktop_pin, GuideFocus(181, 340, 286, 65, 1.08f), GuideDevice.PhoneDemo),
            WalkthroughStep("Verify the connection",
                "Check for Connected · Encrypted below your PC. Open Hardware Remote to try a shortcut.",
                drawable.guide_desktop_connected, GuideFocus(178, 307, 323, 60))
        )
    )

    private val hold = GuideTopic(
        "Adjust a long press", listOf(
            WalkthroughStep("Choose Long tap",
                "In the marker tools, choose Long tap. Drag the new marker where you want to press, then hold it to edit.",
                drawable.guide_gesture_clock, GuideFocus(313, 244, 63, 57, 1.47f)),
            WalkthroughStep("Set the hold duration",
                "Hold for sets how long the finger stays down. Enter 1500 ms for a press lasting 1.5 seconds.",
                drawable.guide_gesture_hold, GuideFocus(180, 314, 326, 54)),
            WalkthroughStep("Set the pause separately",
                "Wait after long tap starts when the finger lifts. Here the pause is 500 ms. Tap Apply to keep both settings.",
                drawable.guide_gesture_hold, GuideFocus(180, 382, 332, 53))
        )
    )

    private val repeat = GuideTopic(
        "Set a repeat count", listOf(
            WalkthroughStep("Open Repeat",
                "After placing markers, tap the looping arrows in the main toolbar.",
                drawable.guide_gesture_play, GuideFocus(323, 334, 47, 45, 1.58f)),
            WalkthroughStep("Decide when to stop",
                "Set a loop count, or choose Until I stop it for continuous playback. Tap Apply. Keep Stop within reach.",
                drawable.guide_gesture_repeat, GuideFocus(180, 370, 323, 57))
        )
    )

    private val text = GuideTopic(
        "Find visible text with OCR", listOf(
            WalkthroughStep("Choose Text (OCR)",
                "In a Flow Builder Screen Understanding node, choose Text (OCR) and tap Capture Text (OCR).",
                drawable.guide_ui_ocr, GuideFocus(180, 353, 322, 117)),
            WalkthroughStep("Select the word",
                "On the Text (OCR) tab, tap the visible word you need, such as Stopwatch. In UI Recognition AI, this tab is called Text.",
                drawable.guide_ui_text, GuideFocus(223, 423, 65, 54, 1.33f)),
            WalkthroughStep("Check the text and action",
                "Review the word and Tap action, then save the target. Return to the node and tap Done.",
                drawable.guide_ui_text, GuideFocus(220, 607, 236, 54, 1.01f))
        )
    )

    private val prompt = GuideTopic(
        "Start from a description", listOf(
            WalkthroughStep("Connect an assistant",
                "Tap Connect assistant and choose an available model. Check which provider will receive your description.",
                drawable.guide_trace_start, GuideFocus(180, 406, 325, 56)),
            WalkthroughStep("Describe the goal",
                "Try “Open YouTube and play focus music”. Review each suggested step before you save it.",
                drawable.guide_trace_prompt, GuideFocus(180, 581, 319, 116))
        )
    )

    private val remote = GuideTopic(
        "Use Volume Up as Up Arrow", listOf(
            WalkthroughStep("Open Hardware Remote",
                "In Devices, check your PC is connected and choose Hardware Remote under Desktop controls.",
                drawable.guide_desktop_connected, GuideFocus(178, 400, 325, 63)),
            WalkthroughStep("Map one press",
                "Expand Volume up. Open the Single tap menu to choose a desktop key.",
                drawable.guide_desktop_shortcut, GuideFocus(182, 341, 291, 51, 1.05f)),
            WalkthroughStep("Choose Up Arrow",
                "Pick Up Arrow. Leave double tap and long press unassigned for this example.",
                drawable.guide_desktop_arrow, GuideFocus(58, 278, 102, 44, 1.65f)),
            WalkthroughStep("Start the remote",
                "Check the mapping, then tap Start Remote. Leave Screen-off controls off for this example.",
                drawable.guide_desktop_remote, GuideFocus(180, 627, 337, 54)),
            WalkthroughStep("Try the button",
                "Place the cursor on the second line of a document on your PC. Press Volume Up once. The cursor should move up.",
                drawable.guide_desktop_active, GuideFocus(177, 342, 307, 51, 1.05f)),
            WalkthroughStep("Stop controlling the PC",
                "Tap Stop in the Hardware Remote Active notification, or tap Stop Remote in the app.",
                drawable.guide_desktop_stop, GuideFocus(93, 331, 77, 52, 1.25f))
        )
    )

    private val rules = GuideTopic(
        "Build a desktop rule", listOf(
            WalkthroughStep("Create a rule",
                "Open Rules and tap New rule. This example silences interruptions when a meeting site opens.",
                drawable.guide_desktop_rules, GuideFocus(180, 628, 332, 50)),
            WalkthroughStep("Name the rule",
                "Enter Quiet meetings. Tap Choose a trigger to define what happens on your PC.",
                drawable.guide_desktop_new_rule, GuideFocus(180, 297, 316, 51)),
            WalkthroughStep("Choose Meeting site opens",
                "Choose Meeting site opens. Website triggers require the browser extension connected to your Desktop Agent.",
                drawable.guide_desktop_trigger, GuideFocus(176, 510, 321, 48)),
            WalkthroughStep("Choose the phone action",
                "For a meeting site trigger, add Turn on Do Not Disturb. Grant access if needed. Check both parts and tap Save rule.",
                drawable.guide_desktop_action, GuideFocus(178, 357, 318, 52)),
            WalkthroughStep("Check the enabled rule",
                "After saving, use the switch to pause this rule. Turn Do Not Disturb off after your meeting.",
                drawable.guide_desktop_rules, GuideFocus(308, 185, 64, 53, 1.1f))
        )
    )

    private val flows = GuideTopic(
        "Find desktop flows", listOf(
            WalkthroughStep("Refresh desktop flows",
                "Save a flow in the Desktop Agent, then tap refresh in Flows on the phone. Check the selected PC before running it.",
                drawable.guide_desktop_flows, GuideFocus(315, 151, 58, 42))
        )
    )

    private val ask = GuideTopic(
        "Ask the connected PC", listOf(
            WalkthroughStep("Describe a desktop task",
                "In Ask, type a task for your connected PC. Keep passwords and personal details out of the request.",
                drawable.guide_desktop_ask, GuideFocus(179, 623, 324, 60))
        )
    )

    private val clip = GuideTopic(
        "Manage clipboard sharing", listOf(
            WalkthroughStep("Choose whether to share",
                "Sync clipboard is separate from pairing. Turn it on only if you want to share copied content with your PC.",
                drawable.guide_desktop_pair, GuideFocus(316, 555, 52, 46, 1.25f))
        )
    )

    private val swipe = GuideTopic(
        "Place a swipe", listOf(
            WalkthroughStep("Choose Swipe",
                "Tap Swipe in the marker tools to add a start point and an end point.",
                drawable.guide_gesture_clock, GuideFocus(313, 296, 64, 60, 1.42f)),
            WalkthroughStep("Set the swipe direction",
                "Drag the blue numbered marker to the start. Move the small endpoint where the finger should lift. Follow the arrow.",
                drawable.guide_gesture_swipe, GuideFocus(180, 388, 153, 142, 1.58f)),
            WalkthroughStep("Keep adding markers",
                "Choose Tap, Long tap or Swipe again to build a sequence. Tap Done after placing all markers.",
                drawable.guide_gesture_swipe, GuideFocus(309, 409, 74, 58, 1.24f))
        )
    )

    private val multi = GuideTopic(
        "Control the order of two taps", listOf(
            WalkthroughStep("Choose the first control",
                "Select Play on the captured screen. Check that its action is Tap.",
                drawable.guide_ui_first, GuideFocus(181, 421, 72, 71, 1.34f)),
            WalkthroughStep("Review both targets",
                "Select Favorite as the second control. Open Selected and use the arrows to put Play first.",
                drawable.guide_ui_order, GuideFocus(181, 525, 310, 99)),
            WalkthroughStep("Handle a missing control",
                "Open Play. If it is optional, turn on Skip if missing. Tap Apply and save both targets.",
                drawable.guide_ui_skip, GuideFocus(181, 536, 314, 56))
        )
    )

    private val area = GuideTopic(
        "Limit the search area", listOf(
            WalkthroughStep("Open Search area",
                "Select the image first, then tap Search area to choose where Autonion looks for it.",
                drawable.guide_visual_target, GuideFocus(182, 543, 104, 57, 1.25f)),
            WalkthroughStep("Use a custom area",
                "Choose Custom area. In this example the picture stays inside the album cover.",
                drawable.guide_visual_area, GuideFocus(260, 544, 166, 45)),
            WalkthroughStep("Drag the dotted border",
                "Drag the corners around the region where the image can appear. Tap Apply. A match outside this area is ignored.",
                drawable.guide_visual_area, GuideFocus(180, 207, 278, 246, 1.04f))
        )
    )

    val features = listOf(
        WalkthroughScript("gesture_recording", "Gesture Recording", AutomationRoutes.GESTURE,
            gesture, listOf(hold, swipe, repeat)),
        WalkthroughScript("screen_ml", "UI Recognition AI", AutomationRoutes.SCREEN_UNDERSTAND,
            ui, listOf(text, multi)),
        WalkthroughScript("visual_trigger", "Visual Triggers", AutomationRoutes.VISUAL_TRIGGER,
            image, listOf(area)),
        WalkthroughScript("flow_builder", "Flow Builder", AutomationRoutes.FLOW_BUILDER,
            flow, listOf(text)),
        WalkthroughScript("semantic_automation", "Record with assistance", AutomationRoutes.FLOW_BUILDER,
            trace, listOf(prompt)),
        WalkthroughScript("system_context", "System Context", AutomationRoutes.SYSTEM_CONTEXT,
            context),
        WalkthroughScript("debugger", "Debugger", AutomationRoutes.DEBUGGER,
            debug),
        WalkthroughScript("cross_device", "Cross-Device Sync", AutomationRoutes.CROSS_DEVICE,
            cross, listOf(remote, rules, flows, ask, clip))
    )

    private val scripts = features.associateBy { it.featureId }
}
