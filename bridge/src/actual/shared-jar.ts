import type { HouseholdStore } from '../auth/store.js';
import { ApiError } from '../errors.js';

export type JarEntry = {
  date: string;
  amount: number; // positive deposit, negative withdrawal, in minor units
  destination: string;
  note: string;
};

export type JarCommand = {
  action: 'create' | 'deposit' | 'withdraw';
  groupId?: string;
  categoryId?: string;
  jarId?: string;
  expectedBalance?: number;
  expectedOther?: number;
  amount?: number;
  note?: string;
};

export function sharedJar(store: HouseholdStore, budget: string) {
  const key = 'sharedJar.' + budget;
  const categoryId = store.getSetting<string>(key);
  const entries = store.getSetting<JarEntry[]>(key + '.entries') ?? [];
  return {
    state: { categoryId, entries },
    create: (id: string) => store.setSetting(key, id),
    record: (entry: JarEntry) => store.setSetting(key + '.entries', [entry, ...entries].slice(0, 30)),
    exclude(id: string | null | undefined) {
      if (categoryId && id === categoryId) throw ApiError.validation('Use the savings jar to move this money manually.');
    },
  };
}
