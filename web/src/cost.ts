import type { RemoteStorage } from './api';

/**
 * S3 Standard, in US dollars: 1 GB for a month (the first 50 TB), and a million uploads.
 * From the price list of AWS of 2026-12-14: https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonS3/current/region_index.json
 */
const AWS_PRICES: Record<string, [storage: number, uploads: number]> = {
  'af-south-1': [0.0274, 6],
  'ap-east-1': [0.025, 5],
  'ap-east-2': [0.0225, 4.23],
  'ap-northeast-1': [0.025, 4.7],
  'ap-northeast-2': [0.025, 4.5],
  'ap-northeast-3': [0.025, 4.7],
  'ap-south-1': [0.025, 5],
  'ap-south-2': [0.025, 5],
  'ap-southeast-1': [0.025, 5],
  'ap-southeast-2': [0.025, 5.5],
  'ap-southeast-3': [0.025, 5],
  'ap-southeast-4': [0.025, 5.5],
  'ap-southeast-5': [0.0225, 4.5],
  'ap-southeast-6': [0.02625, 5.775],
  'ap-southeast-7': [0.0225, 4.5],
  'ca-central-1': [0.025, 5.5],
  'ca-west-1': [0.025, 5.5],
  'eu-central-1': [0.0245, 5.4],
  'eu-central-2': [0.02695, 5.4],
  'eu-north-1': [0.023, 5],
  'eu-south-1': [0.024, 5.3],
  'eu-south-2': [0.023, 5.3],
  'eu-west-1': [0.023, 5],
  'eu-west-2': [0.024, 5.3],
  'eu-west-3': [0.024, 5.3],
  'il-central-1': [0.025, 5.5],
  'me-central-1': [0.025, 5.5],
  'me-south-1': [0.025, 5.5],
  'mx-central-1': [0.02415, 5.25],
  'sa-east-1': [0.0405, 7],
  'sa-west-1': [0.0253, 5.5],
  'us-east-1': [0.023, 5],
  'us-east-2': [0.023, 5],
  'us-gov-east-1': [0.039, 5],
  'us-gov-west-1': [0.039, 5],
  'us-west-1': [0.026, 5.5],
  'us-west-2': [0.023, 5],
};
export const PRICES_OF = 'December 2026';

/** AWS bills by 1024³ bytes. */
const GB = 1024 ** 3;
export const DAYS_PER_MONTH = 365 / 12;

export interface Volume {
  bytes: number;
  recordings: number;
}

/**
 * What recordings cost in dollars: their upload, and their storage until the end of the retention. When the store is as old
 * as the retention, the cost of the recordings of one day is also the bill of one day. undefined: the prices are not known.
 */
export function costOf(store: RemoteStorage, retentionDays: number): ((v: Volume) => number) | undefined {
  if (store.endpoint && !/^https?:\/\/([^/]+\.)?amazonaws\.com(:\d+)?$/.test(store.endpoint)) return undefined;
  const prices = AWS_PRICES[store.region];
  if (!prices) return undefined;
  const [storage, uploads] = prices;
  // A bucket with locks has versions: each deletion first lists them, for the price of an upload.
  const requests = store.lock ? 2 : 1;
  return (v) => (v.bytes / GB) * storage * (retentionDays / DAYS_PER_MONTH) + ((v.recordings * requests) / 1e6) * uploads;
}
