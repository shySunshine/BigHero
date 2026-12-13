package com.bighero.android.slot

import com.bighero.android.model.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotAllocatorTest {

  @Test
  fun ensureSlotsAssigned_assignsLegacyAccountsAcrossFourSlotsDeterministically() {
    val legacy = listOf(
      Account(id = "a1", name = "号1", slotIndex = -1),
      Account(id = "a2", name = "号2", slotIndex = -1),
      Account(id = "a3", name = "号3", slotIndex = -1),
      Account(id = "a4", name = "号4", slotIndex = -1),
      Account(id = "a5", name = "号5", slotIndex = -1),
    )

    val (assigned, changed) = SlotAllocator.ensureSlotsAssigned(legacy)
    assertTrue(changed)
    assertEquals(listOf(0, 1, 2, 3, 0), assigned.map { it.slotIndex })

    // Re-running on already assigned accounts must be a sticky no-op
    val (again, changedAgain) = SlotAllocator.ensureSlotsAssigned(assigned)
    assertFalse(changedAgain)
    assertEquals(assigned, again)
  }

  @Test
  fun ensureSlotsAssigned_preservesExistingSlotAndBalancesNewOnes() {
    val mixed = listOf(
      Account(id = "a1", name = "老主号", slotIndex = 0),
      Account(id = "a2", name = "老三号", slotIndex = 2),
      Account(id = "a3", name = "新号A", slotIndex = -1),
      Account(id = "a4", name = "新号B", slotIndex = -1),
    )

    val (assigned, changed) = SlotAllocator.ensureSlotsAssigned(mixed)
    assertTrue(changed)
    assertEquals(0, assigned[0].slotIndex)
    assertEquals(2, assigned[1].slotIndex)
    assertEquals(1, assigned[2].slotIndex)
    assertEquals(3, assigned[3].slotIndex)
  }

  @Test
  fun allocateNextSlot_picksLeastLoadedLowestSlot() {
    val existing = listOf(
      Account(id = "a1", name = "1", slotIndex = 0),
      Account(id = "a2", name = "2", slotIndex = 1),
      Account(id = "a3", name = "3", slotIndex = 3),
    )
    assertEquals(2, SlotAllocator.allocateNextSlot(existing))

    val fullFour = existing + Account(id = "a4", name = "4", slotIndex = 2)
    assertEquals(0, SlotAllocator.allocateNextSlot(fullFour))
  }
}
