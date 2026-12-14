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
  await input.fill("Mover")
  const row = page
    .locator("#members-popover tbody tr")
    .filter({ hasText: "Mona" })
    .first()
  await row.waitFor({ state: "visible" })
  await row.click()
  const dialog = page.locator(".modal-dialog")
  await expect(dialog).toContainText("to Department Q")
  await expect(dialog).toContainText("does not wait until the tenant is saved")
  await page.locator("#movePersonToTenant").click()
  await expect(dialog).toHaveCount(0)
  await expect(page.locator("#tenants-members")).toContainText("Mover")
  await page.locator("#formBottomSubmit").click()
  await expect(page.locator(".alert-success").first()).toContainText(
    "Tenant saved"
  )
  await expect(page.locator("body")).toContainText("Mover")
})

// TP-03, TP-50: moving is the only way to change someone's tenant
test.describe("the tenant of a member cannot be changed on the edit form", () => {
  const LIN_UUID = "02fdbd68-866f-457a-990c-fbd79bc9b96c"

  test("not by a platform administrator", async ({ page }) => {
    const anet = new Page(page)
    await anet.openAsAdminUser(`/people/${LIN_UUID}`)
    await expect(page.locator("#moveToTenant")).toBeVisible()
    await page.goto(page.url().replace(/(\/people\/[^/?]+)/, "$1/edit"))
    const tenant = page.locator("#tenant").first()
    await expect(tenant).toHaveValue("Tenant #1")
    await expect(tenant).toBeDisabled()
    await page.locator("#formBottomSubmit").click()
    await expect(page.locator(".alert-success").first()).toContainText(
      "Person saved"
    )
    await expect(page.locator("#fg-tenant")).toContainText("Tenant #1")
  })

  test("nor can a member ask to join another tenant", async ({ page }) => {
    const anet = new Page(page)
    await anet.open(`/people/${LIN_UUID}/edit`, "lin")
    await expect(page.locator("#tenant").first()).toBeDisabled()
    await expect(page.locator("#tenantAccessRequest")).toHaveCount(0)
  })
})
