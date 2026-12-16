import { expect, test } from "@playwright/test"
import Page from "../pages/page.js"

// Portugal Cove Ferry Terminal, owned by Tenant #1, which has a publication approval step on it
const LOCATION_PATH = "/locations/95446f93-249b-4aa9-b98a-7bd2c4680718"
// Owned by Department Q
const DEPT_Q_PATH = "/organizations/b3f5d1a8-6c27-4e94-8d0b-72e1c4a9f563"

// TP-16: each tenant has its own approval rules on a record, whichever tenant owns it
test.describe.serial("approval rules on a record of another tenant", () => {
  test("an administrator sets the rules of their own tenant", async ({
    page
  }) => {
    const anet = new Page(page)
    await anet.open(LOCATION_PATH, "quinn")
    await expect(page.locator("#approvals-of-tenant")).toContainText(
      "Department Q"
    )
    const approvals = page.locator("#approvals")
    await expect(approvals).toContainText("No approval steps found")

    await page
      .getByRole("button", { name: "Edit Report publication approvals" })
      .click()
    const dialog = page.locator(".modal-dialog")
    await dialog.locator("#addapprovalStepsButton").click()
    await dialog
      .locator('input[name="approvalSteps.0.name"]')
      .fill("Dept Q approval")
    const approver = dialog.locator('input[name="approvalSteps.0.approvers"]')
    await approver.click()
    await approver.fill("Dept Q Investigator")
    await page
      .locator(".advanced-select-popover tbody tr")
      .filter({ hasText: "Dept Q Investigator" })
      .first()
      .click()
    await dialog.locator(".modal-title").click()
    await dialog.getByRole("button", { name: "Save", exact: true }).click()
    await expect(dialog).toHaveCount(0)
    await expect(approvals).toContainText("Dept Q approval")
    await expect(approvals).toContainText("Dept Q Investigator")
  })

  test("the owner of the record sees its own rules only", async ({ page }) => {
    const anet = new Page(page)
    await anet.openAsAdminUser(LOCATION_PATH)
    const approvals = page.locator("#approvals")
    await expect(approvals).toContainText("Location approval")
    await expect(approvals).not.toContainText("Dept Q")
    await expect(page.locator("#approvals-of-tenant")).toHaveCount(0)
  })

  test("a superuser cannot set rules on a record of another tenant", async ({
    page
  }) => {
    const anet = new Page(page)
    await anet.openAsSuperuser(DEPT_Q_PATH)
    await expect(page.locator("#approvals-of-tenant")).toContainText(
      "Tenant #1"
    )
    await expect(
      page.getByRole("button", { name: "Edit Report publication approvals" })
    ).toHaveCount(0)
  })
})
