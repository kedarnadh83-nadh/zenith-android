package com.zenith.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenithTaskPlannerTest {

    @Test
    fun includesOnlyRecordedVerifiedProgress() {
        val planner = ZenithTaskPlanner()
        planner.recordVerifiedAction(AgentAction.OpenApp("YouTube"))
        planner.recordVerifiedAction(AgentAction.Tap(4))

        val context = planner.planningContext("Find physics lectures", 6)
        assertTrue(context.contains("Task objective: Find physics lectures"))
        assertTrue(context.contains("Opened app YouTube"))
        assertTrue(context.contains("Tapped visible control ID 4"))
        assertTrue(context.contains("Remaining action budget: 6"))
    }

    @Test
    fun boundsProgressHistoryAndDescriptionLength() {
        val planner = ZenithTaskPlanner(maxCompletedActions = 2, maxDescriptionLength = 12)
        planner.recordVerifiedAction(AgentAction.OpenApp("Maps"))
        planner.recordVerifiedAction(AgentAction.OpenApp("YouTube"))
        planner.recordVerifiedAction(AgentAction.OpenApp("Chrome"))

        val context = planner.planningContext("test", -3)
        assertFalse(context.contains("Opened app Maps"))
        assertTrue(context.contains("Opened app"))
        assertTrue(context.contains("Remaining action budget: 0"))
        assertTrue(context.length < 700)
    }

    @Test
    fun clearRemovesProgressAndDoneIsNotRecordedAsAnAction() {
        val planner = ZenithTaskPlanner()
        planner.recordVerifiedAction(AgentAction.OpenApp("Maps"))
        planner.recordVerifiedAction(AgentAction.Done("finished"))

        assertTrue(planner.planningContext("test", 1).contains("Opened app Maps"))
        planner.clear()
        val context = planner.planningContext("test", 1)
        assertFalse(context.contains("Opened app Maps"))
        assertEquals(true, context.contains("Verified actions completed: none"))
    }
}
