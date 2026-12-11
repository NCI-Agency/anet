import { expect, test } from "@playwright/test"
import Page from "../pages/page.js"

// TP-50: a platform administrator adds a member of another tenant on the tenant page, which moves
// them there after the consequences have been shown
test("a platform administrator adds a member of another tenant on the tenant page", async ({
  page
}) => {
  const anet = new Page(page)
  await anet.openAsAdminUser(
    "/admin/tenants/f6211c13-20ba-47df-927e-025ae300cc46/edit"
  )
  const input = page.locator('input[name="members"]').first()
  await input.click()
  await page
    .locator("#members-popover .advanced-select-filters")
    .getByRole("button", { name: "All", exact: true })
    .click()
  await input.fill("Schrute")
  const row = page
    .locator("#members-popover tbody tr")
    .filter({ hasText: "Dwight" })
    .first()
  await row.waitFor({ state: "visible" })
  await row.click()
  const dialog = page.locator(".modal-dialog")
  await expect(dialog).toContainText("to Department Q")
  await expect(dialog).toContainText("does not wait until the tenant is saved")
  await page.locator("#movePersonToTenant").click()
  await expect(dialog).toHaveCount(0)
  await expect(page.locator("#tenants-members")).toContainText("Schrute")
  await page.locator("#formBottomSubmit").click()
  await expect(page.locator(".alert-success").first()).toContainText(
    "Tenant saved"
  )
  await expect(page.locator("body")).toContainText("Schrute")
})
