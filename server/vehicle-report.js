const numeric = {
  appBuild: [1, 2147483647], soc: [0, 100], range: [0, 1500], rangeEv: [0, 1500],
  temp: [0, 60], cabin: [-50, 90], outside: [-70, 90], soh: [0, 100],
  chargeLimit: [50, 100], odometerKm: [0, 10000000], odometerAt: [0, 9999999999],
  climateFan: [0, 8], seatHeatFl: [0, 3], seatHeatFr: [0, 3],
  seatVentFl: [0, 3], seatVentFr: [0, 3], trunk: [0, 1],
};

const flags = [
  "climate", "ignition_on", "headlights", "mirrorsFolded", "headlightControl",
  "windowControl", "climateRecirc", "locked", "sentry", "sentryVehicle",
  "plugged", "charging", "pulsePreheatSupported", "pulsePreheatActive", "book",
];

export const invalidReport = Symbol("invalid-report");
export const reportTooLarge = Symbol("report-too-large");

function numberIn(value, [min, max]) {
  return typeof value === "number" && Number.isFinite(value) && value >= min && value <= max;
}

function record(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function numberFields(object, fields) {
  const clean = {};
  if (!record(object)) return clean;
  for (const [key, limits] of Object.entries(fields)) {
    const value = object[key];
    if (value === null || numberIn(value, limits)) clean[key] = value;
  }
  return clean;
}

export function projectVehicleReport(raw) {
  if (!record(raw) || !Number.isInteger(raw.appBuild) || !numberIn(raw.appBuild, numeric.appBuild)) {
    return invalidReport;
  }

  const clean = numberFields(raw, numeric);
  for (const key of flags) {
    if (typeof raw[key] === "boolean" || raw[key] === null) clean[key] = raw[key];
  }
  if (typeof raw.appVersion === "string" && /^[0-9][A-Za-z0-9._-]{0,47}$/.test(raw.appVersion)) {
    clean.appVersion = raw.appVersion;
  }
  if (typeof raw.departure === "string" && /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/.test(raw.departure)) {
    clean.departure = raw.departure;
  }

  for (const [key, limits] of Object.entries({ windowsPer: [-1, 100], tpms: [0, 8], tpmsTemp: [-70, 150] })) {
    const values = raw[key];
    if (Array.isArray(values) && values.length === 4 &&
        values.every(value => value === null || numberIn(value, limits))) clean[key] = values;
  }
  if (record(raw.chargeMetrics)) {
    clean.chargeMetrics = numberFields(raw.chargeMetrics, { kw: [0, 1000], volts: [0, 1500], amps: [0, 1000] });
  }
  if (["off", "auto", "position", "low", "on"].includes(raw.lightMode)) clean.lightMode = raw.lightMode;
  return clean;
}

export async function readBoundedJson(request, limit) {
  if (!request.body) return invalidReport;
  const reader = request.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let size = 0;
  let raw = "";
  try {
    for (;;) {
      const { value, done } = await reader.read();
      if (done) return JSON.parse(raw + decoder.decode());
      size += value.byteLength;
      if (size > limit) return reportTooLarge;
      raw += decoder.decode(value, { stream: true });
    }
  } catch {
    return invalidReport;
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
