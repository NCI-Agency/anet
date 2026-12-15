import { faker } from "@faker-js/faker"

// These are the users configured in Keycloak, which can be used to execute GQL requests; they
// belong to different tenants, and each of them creates and changes data of their own tenant only
const platformAdmins = ["arthur", "michael"]
export const admins = [...platformAdmins, "mads", "quinn"]
const superusers = [
  ...admins,
  "andrew",
  "bob",
  "dwight",
  "henry",
  "jacob",
  "jim",
  "rebecca"
]
// All users the simulator acts as; stories leave their accounts and positions alone
export const advisors = [
  ...superusers,
  "advisor",
  "bonny",
  "creed",
  "elizabeth",
  "erin",
  "inter",
  "jack",
  "kevin",
  "lin",
  "mona",
  "nick",
  "quentin",
  "reina",
  "reportgirl",
  "reportguy",
  "selena",
  "yoshie"
]
const userTypes = [
  {
    name: "newUser",
    frequency: 1,
    userFunction: async function (value) {
      const username = faker.internet.username()
      return { name: username, password: username }
    }
  },
  {
    name: "existingAdvisor",
    frequency: 1,
    userFunction: async function (value) {
      const username = faker.helpers.arrayElement(advisors)
      return { name: username, password: username }
    }
  },
  {
    name: "existingSuperuser",
    frequency: 1,
    userFunction: async function (value) {
      const username = faker.helpers.arrayElement(superusers)
      return { name: username, password: username }
    }
  },
  {
    name: "existingAdmin",
    frequency: 1,
    userFunction: async function (value) {
      const username = faker.helpers.arrayElement(admins)
      return { name: username, password: username }
    }
  },
  {
    name: "existingPlatformAdmin",
    frequency: 1,
    userFunction: async function (value) {
      const username = faker.helpers.arrayElement(platformAdmins)
      return { name: username, password: username }
    }
  }
]

export default userTypes
