export function formatBytes(bytes: number) {
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let i = 0;
  while (bytes >= 1000 && i < units.length - 1) {
    bytes /= 1000;
    i++;
  }
  return `${bytes < 10 && i > 0 ? bytes.toFixed(1) : Math.round(bytes)} ${units[i]}`;
}

export const formatRate = (kbps: number) => (kbps >= 1000 ? `${(kbps / 1000).toFixed(1)} Mbit/s` : `${kbps} kbit/s`);
const dollars = (digits: number) => new Intl.NumberFormat(undefined, { style: 'currency', currency: 'USD', minimumFractionDigits: digits, maximumFractionDigits: digits });
const cents = dollars(2), tenthsOfCents = dollars(3);
/** Below one dollar, the cost of one camera for a day needs a third decimal. */
export const formatCost = (usd: number) => (usd > 0 && usd < 0.001 ? `< ${tenthsOfCents.format(0.001)}` : (usd < 1 ? tenthsOfCents : cents).format(usd));
export const message = (e: unknown) => (e instanceof Error ? e.message : String(e));
