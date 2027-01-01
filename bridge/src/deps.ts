import { rmSync } from 'node:fs';
import { join } from 'node:path';
import { AccountOps } from './actual/account-ops.js';
import { BankSyncOps } from './actual/bank-sync-ops.js';
import { BudgetOps } from './actual/budget-ops.js';
import type { ActualHost } from './actual/host.js';
import { PlanningOps } from './actual/planning-ops.js';
import { PlanOps } from './actual/plan-ops.js';
import { InsightsOps } from './actual/insights-ops.js';
import { BackupService } from './backups.js';
import { ServerOps } from './server-ops.js';
import { ReportOps } from './actual/report-ops.js';
import { StructureOps } from './actual/structure-ops.js';
import { RuleTools } from './actual/rule-tools.js';
import { AutomationOps } from './actual/automation-ops.js';
import { ReviewOps } from './actual/review-ops.js';
import { BudgetSwitchOps } from './actual/budget-switch-ops.js';
import { AnnualOps } from './actual/annual-ops.js';
import { CategoryTree } from './actual/category-tree.js';
import { OffBooks } from './actual/off-books.js';
import { MortgageOps } from './actual/mortgage-ops.js';
import { IncomeOps } from './actual/income-ops.js';
import { TargetOps } from './actual/target-ops.js';
import { TransferOps } from './actual/transfer-ops.js';
import { DuplicateOps } from './actual/duplicate-ops.js';
import { TransactionOps } from './actual/transaction-ops.js';
import type { HouseholdStore } from './auth/store.js';
import { BankSyncBackfill } from './bank-sync-backfill.js';
import { BankSyncScheduler } from './bank-sync-scheduler.js';
import { SimpleFinKeyFile } from './actual/simplefin-client.js';
import { PlaidVault } from './actual/plaid-client.js';
import { PlaidOps } from './actual/plaid-ops.js';
import type { BridgeConfig } from './config.js';
import type { Deps } from './http/server.js';
import { JobStore } from './jobs.js';
import type { SetupService } from './setup.js';

type Logger = { info: (o: unknown, m?: string) => void; warn: (o: unknown, m?: string) => void };

/** Everything the HTTP layer needs, wired once (main.ts and the tests share it). */
export function createDeps(config: BridgeConfig, store: HouseholdStore, host: ActualHost, setup: SetupService, log: Logger): Deps {
  const jobs = new JobStore();
  const budgetOps = new BudgetOps(host, store);
  const keys = new SimpleFinKeyFile(config.dataDir, config.actualDataDir);
  const bankSync = new BankSyncOps(host, store, keys);
  // Teller closed its API in 2026: drop its leftover secrets (Plaid replaced it).
  rmSync(join(config.dataDir, 'teller.json'), { force: true });
  const plaid = new PlaidOps(host, store, new PlaidVault(config.dataDir), config.plaidApiUrl);
  bankSync.plaid = plaid;
  budgetOps.syncOverlay = (budgetId) => plaid.overlay(budgetId);
  budgetOps.kinds = (budgetId) => store.accountKinds(budgetId);
  const mortgages = new MortgageOps(host, store);
  mortgages.plaidLinked = (budgetId) => new Set(store.plaidLinks(budgetId).map((l) => l.accountId));
  const transfers = new TransferOps(host, store);
  const annual = new AnnualOps(host, store);
  const offBooks = new OffBooks(store);
  const categoryTree = new CategoryTree(store);
  budgetOps.tree = categoryTree;
  bankSync.afterSync = async (budgetId, lib) => {
    // New transactions may be a yearly bill: cover it from the year's amount.
    await annual.applyIn(budgetId, new Date().toISOString().slice(0, 7)).catch(() => undefined);
    return transfers.autoLink(budgetId, lib);
  };
  const backfill = new BankSyncBackfill(host, store, keys, log);
  const backups = new BackupService(config, host, store, log);
  return {
    config,
    store,
    host,
    setup,
    jobs,
    bankSync,
    plaid,
    backfill,
    backups,
    server: new ServerOps(config, host, store, log),
    scheduler: new BankSyncScheduler(host, store, bankSync, jobs, log, Date.now, backfill, backups, annual),
    ops: budgetOps,
    plan: new PlanOps(host, budgetOps, offBooks),
    offBooks,
    insights: new InsightsOps(host, store),
    transactions: new TransactionOps(host, categoryTree, budgetOps),
    review: new ReviewOps(host, store),
    budgetSwitch: new BudgetSwitchOps(host, store),
    transfers,
    duplicates: new DuplicateOps(host, store),
    targets: new TargetOps(host, store),
    mortgages,
    income: new IncomeOps(host, store, offBooks),
    annual,
    automations: new AutomationOps(host, budgetOps),
    ruleTools: new RuleTools(host),
    structure: new StructureOps(host, store, categoryTree),
    planning: new PlanningOps(host, budgetOps),
    accountOps: new AccountOps(host),
    reports: new ReportOps(host, offBooks, categoryTree),
  };
}
