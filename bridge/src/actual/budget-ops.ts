import type { HouseholdStore } from '../auth/store.js';
import { sharedJar, type JarCommand } from './shared-jar.js';
import * as api from '@actual-app/api';
import { ApiError } from '../errors.js';
import {
  budgetTypeFromPrefs,
  toPreferences,
  toAccount,
  toBudgetMonth,
  toCategoryGroup,
  toPayee,
} from '../mappers/index.js';
import { AccountOps } from './account-ops.js';
import type { ActualHost } from './host.js';
import type { CategoryTree, TreeCategory } from './category-tree.js';

/**
 * Budget operations over @actual-app/api. Tier 1 = public API methods, tier 2 = AQL
 * queries, tier 3 = internal handlers via host.internal() (capability-gated).
 */
export class BudgetOps {
  constructor(private readonly host: ActualHost, private readonly store: HouseholdStore) {}

  jar(budgetId: string) {
    return sharedJar(this.store, budgetId);
  }

  changeJar(budgetId: string, month: string, cmd: JarCommand) {
    return this.host.withBudget(budgetId, 'write', async (lib) => {
      const jar = this.jar(budgetId);
      const current = await this.readMonth(month, budgetId);
      if (current.budgetType !== 'envelope') throw ApiError.validation('The jar requires an envelope budget.');
      const groups = current.groups.filter(g => !g.hidden && !g.isIncome);
      const visible = groups.flatMap(g => g.categories.filter(c => !c.hidden));
      const id = jar.state.categoryId;
      if (cmd.action === 'create') {
        if (id) throw ApiError.validation('A jar already exists. Refresh your budget.');
        const group = groups.find(g => g.id === cmd.groupId);
        if (!group) throw ApiError.validation('Choose an expense group.');
        const created = await api.createCategory({ name: 'Savings Jar', group_id: group.id, is_income: false, hidden: false });
        jar.create(created);
      } else {
        if (!id || id !== cmd.jarId) throw ApiError.validation('Refresh your savings jar.');
        const envelope = visible.find(c => c.id === id);
        const deposit = cmd.action === 'deposit';
        const target = visible.find(c => c.id === cmd.categoryId && c.id !== id);
        if (!envelope || (!deposit && !target)) throw ApiError.validation('Choose a visible spending category.');
        const other = deposit ? current.toBudget : target!.balance;
        if (envelope.balance !== cmd.expectedBalance || other !== cmd.expectedOther) {
          throw ApiError.validation('Balances changed. Review the updated amounts before confirming.');
        }
        const amount = cmd.amount;
        if (!amount || !Number.isSafeInteger(amount) || amount < 1 || amount > (deposit ? current.toBudget : envelope.balance)) {
          throw ApiError.validation('There is not enough available for that amount.');
        }
        const prefs = (await api.getPreferences()) as Record<string, unknown>;
        await this.host.internal('budget.moveMoney', lib, 'budget/transfer-category', {
          month, amount, from: deposit ? 'to-budget' : id, to: deposit ? id : target!.id,
          currencyCode: typeof prefs.defaultCurrencyCode === 'string' ? prefs.defaultCurrencyCode : '',
        });
        jar.record({ date: new Date().toISOString(), amount: deposit ? amount : -amount,
          destination: deposit ? 'To Budget' : target!.name, note: cmd.note?.trim() ?? '' });
      }
      return this.readMonth(month, budgetId);
    });
  }

  /** Bank links Actual doesn't know about (Plaid), shown as each account's sync source. */
  syncOverlay?: (budgetId: string) => Map<string, { syncSource: string | null; lastSync: string | null; bankSyncStatus: string | null }>;
  /** Account types set in Centsible (Actual has none). */
  kinds?: (budgetId: string) => Map<string, string>;
  /** Sub-categories (Actual has two levels). */
  tree?: CategoryTree;

  /** child id -> parent id; call inside withBudget. */
  async parents(budgetId: string): Promise<Map<string, string>> {
    if (!this.tree) return new Map();
    return this.tree.parents(budgetId, (await api.getCategories()) as TreeCategory[]);
  }

  accounts(budgetId: string) {
    return this.host.withBudget(budgetId, 'read', async () => {
      const accounts = await api.getAccounts(); // tier 1
      const sync = await AccountOps.syncInfo(); // tier 2: bank link status
      for (const [id, info] of this.syncOverlay?.(budgetId) ?? []) sync.set(id, info);
      const kinds = this.kinds?.(budgetId) ?? new Map<string, string>();
      return Promise.all(accounts.map(async (a) => toAccount(a, await api.getAccountBalance(a.id), sync.get(a.id), kinds.get(a.id) ?? null)));
    });
  }

  categoryGroups(budgetId: string) {
    return this.host.withBudget(budgetId, 'read', async () => {
      const parents = await this.parents(budgetId);
      // Only the dedicated jar screen can spend this reserve. Keep it out of transaction pickers.
      const reserved = this.jar(budgetId).state.categoryId;
      return (await api.getCategoryGroups()).map((g) => {
        const group = toCategoryGroup(g as Record<string, unknown>, parents);
        return { ...group, categories: group.categories.filter(c => c.id !== reserved) };
      });
    });
  }

  payees(budgetId: string) {
    return this.host.withBudget(budgetId, 'read', async () => (await api.getPayees()).map(toPayee));
  }

  preferences(budgetId: string) {
    return this.host.withBudget(budgetId, 'read', async () => toPreferences((await api.getPreferences()) as Record<string, unknown>));
  }

  months(budgetId: string) {
    return this.host.withBudget(budgetId, 'read', () => api.getBudgetMonths());
  }

  month(budgetId: string, month: string) {
    return this.host.withBudget(budgetId, 'read', () => this.readMonth(month, budgetId));
  }

  updateCategoryBudget(budgetId: string, month: string, categoryId: string, patch: { budgeted?: number; carryover?: boolean }) {
    return this.host.withBudget(budgetId, 'write', async () => {
      const jar = this.jar(budgetId);
      jar.exclude(categoryId);
      await this.assertExpenseCategory(categoryId);
      if (patch.budgeted !== undefined) await api.setBudgetAmount(month, categoryId, patch.budgeted);
      if (patch.carryover !== undefined) await api.setBudgetCarryover(month, categoryId, patch.carryover);
      return this.readMonth(month, budgetId);
    });
  }

  moveMoney(budgetId: string, month: string, t: { from: string; to: string; amount: number }) {
    return this.host.withBudget(budgetId, 'write', async (lib) => {
      const jar = this.jar(budgetId);
      jar.exclude(t.from);
      jar.exclude(t.to);
      if (t.from === t.to) throw ApiError.validation('from and to must differ');
      for (const id of [t.from, t.to]) if (id !== 'to-budget') await this.assertExpenseCategory(id);
      const prefs = (await api.getPreferences()) as Record<string, unknown>;
      await this.host.internal('budget.moveMoney', lib, 'budget/transfer-category', {
        month,
        amount: t.amount,
        from: t.from,
        to: t.to,
        currencyCode: typeof prefs.defaultCurrencyCode === 'string' ? prefs.defaultCurrencyCode : '',
      });
      return this.readMonth(month, budgetId);
    });
  }

  hold(budgetId: string, month: string, amount: number | null) {
    return this.host.withBudget(budgetId, 'write', async () => {
      if (amount === null) await api.resetBudgetHold(month);
      else await api.holdBudgetForNextMonth(month, amount);
      return this.readMonth(month, budgetId);
    });
  }

  /**
   * Fills budgets from `#template` lines in category notes (tier 3). `overwrite` replaces
   * amounts already budgeted; otherwise only empty categories are filled.
   */
  applyTemplates(budgetId: string, month: string, overwrite: boolean) {
    return this.host.withBudget(budgetId, 'write', async (lib) => {
      const result = await this.host.internal<{ type?: string; message?: string; pre?: string }>(
        'budget.templates',
        lib,
        overwrite ? 'budget/overwrite-goal-template' : 'budget/apply-goal-template',
        { month },
      );
      const monthDto = await this.readMonth(month, budgetId);
      return { month: monthDto, message: templateMessage(result) };
    });
  }

  /** Validates every #template line and says what's wrong (tier 3). */
  checkTemplates(budgetId: string) {
    return this.host.withBudget(budgetId, 'read', async (lib) => {
      const result = await this.host.internal<{ type?: string; message?: string; pre?: string }>('budget.templates', lib, 'budget/check-templates', {});
      return { ok: result?.type !== 'error', message: templateMessage(result) };
    });
  }

  /** The month as the app sees it. Other ops return it after changing budget amounts. */
  async readMonth(month: string, budgetId: string) {
    const months = await api.getBudgetMonths();
    if (!months.includes(month)) throw ApiError.notFound(`No budget data for ${month}`);
    const [raw, prefs, parents] = await Promise.all([
      api.getBudgetMonth(month),
      api.getPreferences(),
      this.parents(budgetId),
    ]);
    return { ...toBudgetMonth(raw as Record<string, unknown>, budgetTypeFromPrefs(prefs as Record<string, unknown>), parents),
      sharedJar: this.jar(budgetId).state };
  }

  private async assertExpenseCategory(categoryId: string) {
    const cat = (await api.getCategories()).find((c) => c.id === categoryId);
    if (!cat) throw ApiError.validation(`Unknown category ${categoryId}`);
    if (cat.is_income) throw ApiError.validation('Income categories are not budgeted in envelope mode');
  }
}

function templateMessage(r: { type?: string; message?: string; pre?: string } | null | undefined): string {
  const known: Record<string, string> = {
    'templates-applied': 'Goals applied',
    'templates-check-passed': 'All goal templates look good',
    'no-templates': 'No categories have #template notes yet',
  };
  const base = r?.message ? (known[r.message] ?? r.message) : 'Done';
  return r?.pre ? `${base}: ${r.pre}` : base;
}
