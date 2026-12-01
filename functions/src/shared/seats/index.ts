// The one seat-update path (ADR 0013, contract inside #40). Accept, decline and (later) remove,
// leave, withdraw, cancel and end all go through: `loadSeatContext` (every read) -> a pure planner ->
// `applySeatPlan` (every write). Changes only through a contract Issue.

export { loadSeatContext, loadClose, loadCloseChunk, type LoadSeatOptions } from "./load.ts";
export { closeSeries, CLOSE_CHUNK_WRITES, type CloseOptions, type CloseResult, type CloseLogger } from "./close.ts";
export { applySeatPlan, countSeatWrites } from "./apply.ts";
export {
  planAccept,
  planDecline,
  planRemove,
  planLeave,
  planCloseSeries,
  planCloseAtomic,
  planCloseChunk,
  closeEvent,
  scheduleConflicts,
  pendingConflictEntries,
  SeatRefusal,
  SeatDataError,
  SeatWriteLimitError,
  MAX_TX_WRITES,
  type SeatContext,
  type CloseContext,
  type CloseChunkContext,
  type CloseKind,
  type SeatPlan,
  type SeatKind,
  type SeatRefusalReason,
  type ConflictTarget,
  type RequestDayPatch,
  type SeatRequestRef,
} from "./plan.ts";
