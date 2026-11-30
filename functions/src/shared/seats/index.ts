// The one seat-update path (ADR 0013, contract inside #40). Accept, decline and (later) remove,
// leave, withdraw, cancel and end all go through: `loadSeatContext` (every read) -> a pure planner ->
// `applySeatPlan` (every write). Changes only through a contract Issue.

export { loadSeatContext, type LoadSeatOptions } from "./load.ts";
export { applySeatPlan, countSeatWrites } from "./apply.ts";
export {
  planAccept,
  planDecline,
  planRemove,
  planLeave,
  scheduleConflicts,
  pendingConflictEntries,
  SeatRefusal,
  SeatDataError,
  SeatWriteLimitError,
  MAX_TX_WRITES,
  type SeatContext,
  type SeatPlan,
  type SeatKind,
  type SeatRefusalReason,
  type ConflictTarget,
  type RequestDayPatch,
  type SeatRequestRef,
} from "./plan.ts";
