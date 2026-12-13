package com.bighero.android.slot

import com.bighero.android.model.Account

/**
 * Deterministic, sticky process-slot allocator across 4 renderer slots:
 * - Slot 0: Main process (default WebView data dir; preserves existing user logins)
 * - Slots 1..3: Dedicated isolated processes (`:slot1`, `:slot2`, `:slot3`)
 *
 * Once assigned, an account keeps its [Account.slotIndex] permanently so its per-process
 * WebView data directory (cookies, IndexedDB, OPFS) never drifts across restarts.
 */
object SlotAllocator {
  const val TOTAL_SLOTS = 4

  /**
   * Ensures every account has a valid `slotIndex` in `0 until TOTAL_SLOTS`.
   * Returns Pair(updatedAccounts, changed).
   */
  fun ensureSlotsAssigned(accounts: List<Account>): Pair<List<Account>, Boolean> {
    if (accounts.isEmpty()) return accounts to false
    var changed = false
    val counts = IntArray(TOTAL_SLOTS)
    for (acc in accounts) {
      if (acc.slotIndex in 0 until TOTAL_SLOTS) {
        counts[acc.slotIndex]++
      }
    }
    val updated = accounts.map { acc ->
      if (acc.slotIndex in 0 until TOTAL_SLOTS) {
        acc
      } else {
        changed = true
        val chosen = pickLeastLoadedSlot(counts)
        counts[chosen]++
        acc.copy(slotIndex = chosen)
      }
    }
    return updated to changed
  }

  /**
   * Picks the least-loaded slot index (preferring lowest slot number on ties, so the 1st account
   * gets Slot 0, 2nd gets Slot 1, 3rd gets Slot 2, 4th gets Slot 3).
   */
  fun allocateNextSlot(existingAccounts: List<Account>): Int {
    val counts = IntArray(TOTAL_SLOTS)
    for (acc in existingAccounts) {
      if (acc.slotIndex in 0 until TOTAL_SLOTS) {
        counts[acc.slotIndex]++
      }
    }
    return pickLeastLoadedSlot(counts)
  }

  private fun pickLeastLoadedSlot(counts: IntArray): Int {
    var bestIdx = 0
    var bestCount = counts[0]
    for (i in 1 until counts.size) {
      if (counts[i] < bestCount) {
        bestCount = counts[i]
        bestIdx = i
      }
    }
    return bestIdx
  }
}
