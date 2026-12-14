import { expect, test } from "@playwright/test"
import Page from "../pages/page.js"

// Steve Steveson, a contact owned by Tenant #1 with a phone number and an email address
const PERSON_PATH = "/people/90fa5784-9e63-4353-8119-357bcd88e287"
// Erin Erinson
const REGULAR_USER_PATH = "/people/df9c7381-56ac-4bc5-8e24-ec524bccd7e9"
const NOT_SHARED = "Not available, or not shared with you"
const TENANT_EMAIL_ADDRESS = "steve@example.com"
const PUBLIC_EMAIL_ADDRESS = "steve.public@example.com"

const openTab = async (page, name) => page.getByRole("tab", { name }).click()

const getPublicEmailAddress = page =>
  page.locator('input[name="emailAddresses.0.address"]')

const getTenantEmailAddress = page =>
  page.locator('input[name="tenantProfile.emailAddresses.0.address"]')

const save = async page => {
  await page.locator("#formBottomSubmit").click()
  await expect(page.locator(".alert-success")).toContainText("Person saved")
}

// TP-52: a public profile for all ANET users, and one for the tenant that owns the person
test.describe.serial("public and tenant profile of a person", () => {
  test("contact details start in the tenant profile", async ({ page }) => {
    const anet = new Page(page)
    // jim is a member of the community that may see these
    await anet.open(PERSON_PATH, "jim")
    await expect(page.locator("#tenant-profile")).toContainText(
      "Tenant #1 profile"
    )
    await expect(page.getByText(TENANT_EMAIL_ADDRESS)).toHaveCount(1)
    await expect(page.locator("#fg-emailAddresses")).toContainText(
      "No email addresses available"
    )
  })

  test("other users of the tenant see that they may not see these", async ({
    page
  }) => {
    const anet = new Page(page)
    await anet.open(PERSON_PATH, "erin")
    await expect(page.getByText(NOT_SHARED)).toHaveCount(2)
    await expect(page.getByText(TENANT_EMAIL_ADDRESS)).toHaveCount(0)
  })

  test("errors on the other tab are shown when saving", async ({ page }) => {
    const anet = new Page(page)
    await anet.open(`${PERSON_PATH}/edit`, "mads")
    await openTab(page, "Tenant #1 profile")
    await getTenantEmailAddress(page).fill("not an email address")
    await openTab(page, "Public profile")
    await expect(getTenantEmailAddress(page)).toBeHidden()
    await page.locator("#formBottomSubmit").click()
    await expect(getTenantEmailAddress(page)).toBeVisible()
    await expect(page.getByText("Address must be a valid email")).toBeVisible()
  })

  test("an administrator adds a public email address", async ({ page }) => {
    const anet = new Page(page)
    await anet.open(`${PERSON_PATH}/edit`, "mads")
    await getPublicEmailAddress(page).fill(PUBLIC_EMAIL_ADDRESS)
    await save(page)
    await expect(page.locator("#fg-emailAddresses")).toContainText(
      PUBLIC_EMAIL_ADDRESS
    )
    await expect(page.getByText(TENANT_EMAIL_ADDRESS)).toHaveCount(1)
  })

  test("other tenants see only the public profile", async ({ page }) => {
    const anet = new Page(page)
    await anet.open(PERSON_PATH, "quinn")
    await expect(page.locator("#fg-emailAddresses")).toContainText(
      PUBLIC_EMAIL_ADDRESS
    )
    await expect(page.locator("#tenant-profile")).toHaveCount(0)
    await expect(page.getByText(TENANT_EMAIL_ADDRESS)).toHaveCount(0)
  })

  test("the administrator removes the public email address", async ({
    page
  }) => {
    const anet = new Page(page)
    await anet.open(`${PERSON_PATH}/edit`, "mads")
    await getPublicEmailAddress(page).fill("")
    await save(page)
    await expect(page.getByText(PUBLIC_EMAIL_ADDRESS)).toHaveCount(0)
  })

  test("a user edits both profiles of their own", async ({ page }) => {
    const anet = new Page(page)
    await anet.open(`${REGULAR_USER_PATH}/edit`, "erin")
    await expect(getPublicEmailAddress(page)).toBeEditable()
    await openTab(page, "Tenant #1 profile")
    await expect(getTenantEmailAddress(page)).toHaveValue("erin@example.com")
    await expect(getTenantEmailAddress(page)).toBeEditable()
  })
})
