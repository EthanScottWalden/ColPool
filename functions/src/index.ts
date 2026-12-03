import { setGlobalOptions } from "firebase-functions/v2";
import { ping as pingFunction } from "./ping.js";

setGlobalOptions({ region: "us-west2" });

// Emulator-only: see ping.ts.
export const ping = process.env["FUNCTIONS_EMULATOR"] === "true" ? pingFunction : undefined;

export { signUp } from "./signUp.js";
export { routePreview } from "./routePreview.js";
export { postSeries } from "./postSeries.js";
export { sendRequest } from "./sendRequest.js";
export { decideRequestDay } from "./decideRequestDay.js";
export { removeRiderDay } from "./removeRiderDay.js";
export { leaveRequest } from "./leaveRequest.js";
export { endSeries } from "./endSeries.js";
export { cancelSeries } from "./cancelSeries.js";
export { exportTrips } from "./exportTrips.js";
