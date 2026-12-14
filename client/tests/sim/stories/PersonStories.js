import { allFakers, allLocales, faker } from "@faker-js/faker"
import Model from "components/Model"
import { OTHER_PHONE_NUMBER_TYPE } from "components/PhoneNumberInputTable"
import { countries, getCountryCode } from "countries-list"
import _isEmpty from "lodash/isEmpty"
import { Location, Person } from "models"
import Settings from "settings"
import {
  createEmailAddresses,
  createHtmlParagraphs,
  fuzzy,
  getRandomObject,
  getUserInfo,
  identity,
  populate,
  runGQL
} from "../simutils"
import afghanFirstNames from "./afghanFirstNames"
import afghanSurnames from "./afghanSurnames"

const PHONE_NUMBER_TYPES = [
  ...Settings.fields.person.phoneNumber.types,
  OTHER_PHONE_NUMBER_TYPE
]

const availableLocales = Object.keys(allLocales)
const availableRanks = Settings.fields.person.ranks.map(r => r.value)

function afghanName(gender) {
  const genderForName =
    gender === "NOT SPECIFIED" ? undefined : gender.toLowerCase().charAt(0)
  return {
    givenName: faker.helpers.arrayElement(
      afghanFirstNames.filter(d => !genderForName || d.gender === genderForName)
    ).name,
    familyName: faker.helpers.arrayElement(afghanSurnames).name
  }
}

function getLocale(country) {
  const defaultLangCode = "en"
  const countryCode = getCountryCode(country.name) || country.digram
  const countryByCode = countries[countryCode]
  // Some hacks for picking country-specific languages supported by faker
  const fakerHacks = {
    AT: "de_AT",
    AU: "en_AU",
    BE: "nl_BE",
    GB: "en_GB",
    NO: "nb_NO",
    PT: "pt_PT",
    US: "en_US"
  }
  const langCode =
    fakerHacks[countryCode] ||
    (_isEmpty(countryByCode?.languages)
      ? defaultLangCode
      : faker.helpers.arrayElement(countryByCode.languages))

  return availableLocales.includes(langCode) ? langCode : defaultLangCode
}

function personName(gender, locale) {
  const genderForName =
    gender === "NOT SPECIFIED" ? undefined : gender.toLowerCase()
  const localeFaker = allFakers[locale]
  return {
    givenName: localeFaker.person.firstName(genderForName),
    familyName: localeFaker.person.lastName(genderForName)
  }
}

function phoneNumbers(locale) {
  const localeFaker = allFakers[locale]
  const phoneNumbers = []
  const n = faker.number.int({ max: 3 })
  for (let i = 0; i < n; i++) {
    const type = faker.helpers.arrayElement(PHONE_NUMBER_TYPES)
    const details = localeFaker.phone.number()
    phoneNumbers.push({ type, details })
  }
  return phoneNumbers
}

function createUsers(domainUsername) {
  if (domainUsername) {
    return [{ domainUsername }]
  }
  return null
}

async function randomPerson(user, isUser, status) {
  const gender = fuzzy.withProbability(0.1)
    ? "NOT SPECIFIED"
    : fuzzy.withProbability(0.5)
      ? "MALE"
      : "FEMALE"
  const country = await getRandomObject(
    "locations",
    { type: Location.LOCATION_TYPES.COUNTRY },
    "uuid name digram"
  )
  const locale = getLocale(country)
  const name = (fuzzy.withProbability(0.1) ? afghanName : personName)(
    gender,
    locale
  )
  const rank = faker.helpers.arrayElement(availableRanks)
  let domainUsername
  if (isUser) {
    domainUsername = faker.internet.username({
      firstName: name.givenName,
      lastName: name.familyName
    })
  }
  let email
  if (isUser || fuzzy.withProbability(0.25)) {
    email = faker.internet.email({
      firstName: name.givenName,
      lastName: name.familyName
    })
  }
  let tenant
  if (isUser) {
    // Only a platform administrator can create users in other tenants
    const { tenantUuid, isPlatformAdmin } = await getUserInfo(user)
    tenant = isPlatformAdmin
      ? await getRandomObject("tenants")
      : { uuid: tenantUuid }
  }

  return {
    familyName: () => name.familyName,
    givenName: () => name.givenName,
    status: () => status || Model.STATUS.ACTIVE,
    country: () => country,
    rank: () => rank,
    gender: () => gender,
    phoneNumber: () => phoneNumbers(locale),
    endOfTourDate: () => faker.date.future(),
    biography: async () => await createHtmlParagraphs(),
    user: () => isUser,
    users: () => createUsers(domainUsername),
    tenant,
    emailAddresses: () => createEmailAddresses(isUser, email)
  }
}

function modifiedPerson(locale) {
  return {
    familyName: identity,
    givenName: identity,
    status: identity,
    country: identity,
    rank: identity,
    gender: identity,
    phoneNumber: () => phoneNumbers(locale),
    endOfTourDate: () => faker.date.future(),
    biography: async () => await createHtmlParagraphs(),
    user: identity,
    users: identity,
    emailAddresses: (value, instance) => {
      const email = faker.internet.email({
        firstName: instance.givenName,
        lastName: instance.familyName
      })
      return createEmailAddresses(instance.user, email)
    }
  }
}

const _createPerson = async function (user, isUser, status) {
  const person = Person.filterClientSideFields(new Person())
  const personGenerator = await populate(
    person,
    await randomPerson(user, isUser, status)
  )
  await personGenerator.familyName.always()
  await personGenerator.givenName.always()
  await personGenerator.status.always()
  await personGenerator.rank.always()
  await personGenerator.user.always()
  await personGenerator.users.always()
  await personGenerator.phoneNumber.always()
  await personGenerator.tenant.always()
  await personGenerator.country.always()
  await personGenerator.gender.always()
  await personGenerator.endOfTourDate.always()
  await personGenerator.biography.always()
  await personGenerator.emailAddresses.always()

  const fullName = Person.fullName(person)
  console.debug(
    `Creating ${person.user ? "user " : ""}${
      person.gender.toLowerCase().green
    } ${fullName.green}`
  )

  return (
    await runGQL(user, {
      query:
        "mutation($person: PersonInput!) { createPerson(person: $person) { uuid } }",
      variables: { person }
    })
  ).data.createPerson
}

const updatePerson = async function (user) {
  const totalCount = (
    await runGQL(user, {
      query: `
      query {
        personList(query: {
          pageNum: 0,
          pageSize: 1,
          status: ${Model.STATUS.ACTIVE}
        }) {
          totalCount
        }
      }
    `,
      variables: {}
    })
  ).data.personList.totalCount
  if (totalCount === 0) {
    return null
  }
  const random = faker.number.int({ max: totalCount - 1 })
  const people = (
    await runGQL(user, {
      query: `
      query {
        personList(query: {
          pageNum: ${random},
          pageSize: 1,
          status: ${Model.STATUS.ACTIVE}
        }) {
          list {
            uuid
            biography
            country {
              uuid
            }
            endOfTourDate
            gender
            familyName
            givenName
            user
            users {
              uuid
              domainUsername
            }
            phoneNumber {
              type
              details
            }
            rank
            role
            status
            tenant {
              uuid
            }
          }
        }
      }
    `,
      variables: {}
    })
  ).data.personList.list

  const person = people && people[0]
  const personGenerator = await populate(
    person,
    modifiedPerson(getLocale(person.country))
  )
  await personGenerator.familyName.rarely()
  await personGenerator.givenName.rarely()
  await personGenerator.user.never()
  await personGenerator.users.never()
  await personGenerator.phoneNumber.sometimes()
  await personGenerator.rank.sometimes()
  await personGenerator.country.never()
  await personGenerator.gender.never()
  await personGenerator.endOfTourDate.sometimes()
  await personGenerator.biography.often()
  await personGenerator.emailAddresses.rarely()

  return (
    await runGQL(user, {
      query:
        "mutation($person: PersonInput!) { updatePerson(person: $person) }",
      variables: { person }
    })
  ).data.updatePerson
}

const _deletePerson = async function (user) {
  const totalCount = (
    await runGQL(user, {
      query: `
      query {
        personList(query: {
          pageNum: 0,
          pageSize: 1,
          status: ${Model.STATUS.ACTIVE}
      }) {
        totalCount
      }
    }
  `,
      variables: {}
    })
  ).data.personList.totalCount
  if (totalCount === 0) {
    return null
  }
  let person
  for (let i = 0; i < Math.max(totalCount, 10); i++) {
    const random = faker.number.int({ max: totalCount - 1 })
    const people = (
      await runGQL(user, {
        query: `
        query {
          personList(query: {
            pageNum: ${random},
            pageSize: 1,
            status: ${Model.STATUS.ACTIVE}
        }) {
          list {
            uuid
            familyName
            givenName
            biography
            country {
              uuid
            }
            endOfTourDate
            gender
            phoneNumber {
              type
              details
            }
            rank
            status
            position {
              uuid
            }
          }
        }
      }
    `,
        variables: {}
      })
    ).data.personList.list.filter(p => !p.position)
    person = people && people[0]
    if (person) {
      break
    }
  }
  if (person) {
    person.status = Model.STATUS.INACTIVE

    const fullName = Person.fullName(person)
    console.debug(`Deleting/Deactivating ${fullName.green}`)
    // This should DEACTIVATE a person. Note: only possible if (s)he is removed from position.
    return (
      await runGQL(user, {
        query:
          "mutation($person: PersonInput!) { updatePerson(person: $person) }",
        variables: { person }
      })
    ).data.updatePerson
  } else {
    console.debug("No person to delete")
    return null
  }
}

async function countPersons(user) {
  return (
    await runGQL(user, {
      query: `
      query {
        personList(query: {
          pageNum: 0,
          pageSize: 1
        }) {
          totalCount
        }
      }
    `,
      variables: {}
    })
  ).data.personList.totalCount
}

const createPerson = async function (user, grow, args) {
  if (grow) {
    const count = await countPersons(user)
    if (!grow(count)) {
      console.debug(`Skipping create person (currently ${count} persons exist)`)
      return "(skipped)"
    }
  }
  return _createPerson(user, args?.user, args?.status)
}

const deletePerson = async function (user, grow) {
  if (grow) {
    const count = await countPersons(user)
    if (grow(count)) {
      console.debug(`Skipping delete person (currently ${count} persons exist)`)
      return "(skipped)"
    }
  }
  return _deletePerson(user)
}

export { createPerson, updatePerson, deletePerson }
