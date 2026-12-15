import { faker } from "@faker-js/faker"
import Model from "components/Model"
import _isEmpty from "lodash/isEmpty"
import { Location, Person, Position, PositionRole } from "models"
import moment from "moment"
import { admins, advisors } from "../scenarios/users/userTypes"
import {
  createEmailAddresses,
  createHtmlParagraphs,
  fuzzy,
  getRandomObject,
  getUserInfo,
  identity,
  pickRandom,
  populate,
  runGQL
} from "../simutils"

/**
 * Gets all informative attributes for of a position given its uuid
 *
 * @param {*} user The user to retrieve the information
 * @param {*} uuid The uuid of the position to retrieve
 */
async function getPosition(user, uuid) {
  return (
    await runGQL(user, {
      query: `
      query {
        position(uuid: "${uuid}") {
          uuid
          name
          previousPeople {
            startTime
            endTime
            primary
            person {
              uuid
              familyName
              givenName
              previousPositions {
                startTime
                endTime
                primary
              }
            }
          }
        }
      }
    `,
      variables: {}
    })
  ).data.position
}

const POSITION_FIELDS = `
  uuid
  updatedAt
  name
  code
  status
  type
  role
  location {
    uuid
  }
  associatedPositions {
    uuid
    name
  }
  organization {
    uuid
  }
  person {
    uuid
  }
`

/**
 * Gets a position as it is now, with the fields needed to update it
 */
async function getPositionForUpdate(user, uuid) {
  return (
    await runGQL(user, {
      query: `
      query ($uuid: String!) {
        position(uuid: $uuid) {
          ${POSITION_FIELDS}
        }
      }
    `,
      variables: { uuid }
    })
  ).data.position
}

const isSimAdmin = person =>
  (person?.users ?? []).some(u => admins.includes(u.domainUsername))

const isSimUser = person =>
  (person?.users ?? []).some(u => advisors.includes(u.domainUsername))

/**
 * Gives a random active organization of the user's own tenant
 */
async function getRandomOrganization(user, fields = "uuid shortName") {
  const { tenantUuid } = await getUserInfo(user)
  const organization = await getRandomObject(
    "organizations",
    { status: Model.STATUS.ACTIVE },
    `${fields} ownerTenant { uuid }`,
    o => o.ownerTenant?.uuid !== tenantUuid
  )
  if (!organization) {
    return null
  }
  const { ownerTenant, ...organizationOnly } = organization
  return organizationOnly
}

/**
 * Creates a template to fill a position with random data
 *
 * @param organizations The list of organizations to choose from
 */
function randomPositionTemplate(organizations) {
  return {
    type: () => getPositionType(),
    status: () =>
      fuzzy.withProbability(0.9) ? Model.STATUS.ACTIVE : Model.STATUS.INACTIVE,
    person: identity,
    organization: () => pickRandom(organizations),
    name: () => faker.person.jobTitle(),
    location: identity,
    role: () => getPositionRole(),
    code: identity,
    description: async () => await createHtmlParagraphs(),
    associatedPositions: identity
  }
}

function getPositionType() {
  return fuzzy.withProbability(0.9)
    ? Position.TYPE.REGULAR
    : fuzzy.withProbability(0.9)
      ? Position.TYPE.SUPERUSER
      : fuzzy.withProbability(0.9)
        ? Position.TYPE.ADMINISTRATOR
        : Position.TYPE.PLATFORM_ADMINISTRATOR
}

function getPositionRole() {
  return fuzzy.withProbability(0.9)
    ? PositionRole.MEMBER.toString()
    : fuzzy.withProbability(0.9)
      ? PositionRole.DEPUTY.toString()
      : PositionRole.LEADER.toString()
}

/**
 * Create a new position for some random (sub)organization
 *
 * @param {*} user The user that creates the position
 */
const _createPosition = async function (user) {
  const position = Position.filterClientSideFields(new Position())
  const code = faker.lorem.slug()
  // Positions can only be created in organizations of the user's own tenant
  const { tenantUuid, isPlatformAdmin } = await getUserInfo(user)
  const organization = await getRandomOrganization(
    user,
    "uuid emailAddresses { network address }"
  )
  if (!organization) {
    console.debug("No organization to create a position in")
    return "(nop)"
  }
  const location = await getRandomObject("locations", {
    type: Location.LOCATION_TYPES.POINT_LOCATION
  })
  let emailAddresses
  if (fuzzy.withProbability(0.5)) {
    emailAddresses = createEmailAddresses(
      fuzzy.withProbability(0.5),
      `pos_${code}`,
      organization.emailAddresses
    )
  }

  const template = {
    name: () => faker.person.jobTitle(),
    code,
    type: () => getPositionType(),
    status: () =>
      fuzzy.withProbability(0.9) ? Model.STATUS.ACTIVE : Model.STATUS.INACTIVE,
    organization,
    location,
    role: () => getPositionRole(),
    description: async () => await createHtmlParagraphs(),
    emailAddresses
  }

  const positionGenerator = await populate(position, template)
  await positionGenerator.name.always()
  await positionGenerator.code.sometimes()
  await positionGenerator.type.always()
  await positionGenerator.status.always()
  await positionGenerator.organization.always()
  await positionGenerator.location.always()
  await positionGenerator.role.always()
  await positionGenerator.description.always()
  await positionGenerator.emailAddresses.always()

  console.debug(`Creating position ${position.name.green}`)
  const createdPosition = (
    await runGQL(user, {
      query: `
        mutation ($position: PositionInput!) {
          createPosition(position: $position) {
            uuid
            name
          }
        }
      `,
      variables: {
        position
      }
    })
  ).data.createPosition

  // Put a person of the user's own tenant in this position; the administrators the simulator uses
  // must keep theirs
  const person = await getRandomObject(
    "people",
    {},
    "uuid familyName givenName ownerTenant { uuid } users { domainUsername }",
    randomObject =>
      randomObject.ownerTenant?.uuid !== tenantUuid || isSimAdmin(randomObject)
  )
  if (!person) {
    return createdPosition
  }
  const primary = faker.datatype.boolean(0.75)
  const fullName = Person.fullName(person)
  console.debug(
    `Putting ${fullName.green} in ${primary ? "primary" : "additional"} position of ${createdPosition.name.green}`
  )
  await runGQL(user, {
    query: `
      mutation($uuid: String!, $person: PersonInput!, $primary: Boolean!) {
        putPersonInPosition(uuid: $uuid, person: $person, primary: $primary)
      }
    `,
    variables: {
      person: {
        uuid: person.uuid
      },
      uuid: createdPosition.uuid,
      primary
    }
  })

  // Update the position history
  const assignedPosition = await getPosition(user, createdPosition.uuid)
  const firstHistoryItem = assignedPosition.previousPeople[0]
  // Only platform administrators can change the history
  if (
    isPlatformAdmin &&
    firstHistoryItem.person.previousPositions.length <= 1
  ) {
    // Set startTime back by a year
    firstHistoryItem.startTime = moment(firstHistoryItem.startTime).subtract(
      1,
      "year"
    )
    // This next mutation could fail because of history conflicts, but we don't care (much)
    console.debug(`Updating position history for ${position.name.green}`)
    try {
      await runGQL(user, {
        query: `
        mutation ($position: PositionInput!) {
          updatePositionHistory(position: $position)
        }
      `,
        variables: {
          position: assignedPosition
        }
      })
    } catch (e) {
      console.debug("Position history not updated")
    }
  }
  return assignedPosition
}

/**
 * Remove some random organization.
 *
 * @param {*} user
 */
/* eslint-disable no-unused-vars */
const _deletePosition = async function (user) {
  const type = Position.TYPE.REGULAR
  const position = await getRandomPosition(user, {
    isFilled: false,
    status: Model.STATUS.INACTIVE,
    type: [type]
  })

  if (position) {
    console.debug(`Removing position of ${position.name.green}`)
    return (
      await runGQL(user, {
        query: `
        mutation($uuid: String!) {
          deletePosition(uuid: $uuid)
        }
      `,
        variables: {
          uuid: position.uuid
        }
      })
    ).data.deletePosition
  } else {
    console.debug(`No INACTIVE ${type.toLowerCase()} position to delete`)
    return "(nop)"
  }
}
/* eslint-enable no-unused-vars */

/**
 * Remove some random organization.
 *
 * @param {*} user
 */
const _deactivatePosition = async function (user) {
  const type = Position.TYPE.REGULAR
  let position = await getRandomPosition(user, {
    isFilled: false,
    status: Model.STATUS.ACTIVE,
    type: [type]
  })

  if (position) {
    position = await getPositionForUpdate(user, position.uuid)
    position.status = Model.STATUS.INACTIVE

    console.debug(`Removing position of ${position.name.green}`)
    return (
      await runGQL(user, {
        query: `
        mutation ($position: PositionInput!) {
          updatePosition(position: $position)
        }
      `,
        variables: {
          position
        }
      })
    ).data.updatePosition
  } else {
    console.debug(`No INACTIVE ${type.toLowerCase()} position to delete`)
    return "(NOP)"
  }
}

const updatePosition = async function (user) {
  const type = Position.TYPE.REGULAR
  let position = await getRandomPosition(user, {
    isFilled: false,
    type: [type]
  })

  if (position) {
    console.debug(`Updating position of ${position.name.green}`)

    const organization = await getRandomOrganization(user)
    const organizations = organization
      ? [organization]
      : [position.organization]
    position = await getPositionForUpdate(user, position.uuid)

    const positionGenerator = await populate(
      position,
      randomPositionTemplate(organizations)
    )
    await positionGenerator.name.sometimes()
    await positionGenerator.status.often()
    await positionGenerator.type.never()
    await positionGenerator.organization.rarely()
    await positionGenerator.code.sometimes()

    return (
      await runGQL(user, {
        query: `
        mutation ($position: PositionInput!) {
          updatePosition(position: $position)
        }
      `,
        variables: {
          position
        }
      })
    ).data.updatePosition
  } else {
    console.debug("No position to update")
    return "(nop)"
  }
}

/**
 * Assign a random (free) person to a random (free) position
 *
 * @param {*} user  The user to do the assignment
 */
const putPersonInPosition = async function (user) {
  // People and positions of the user's own tenant only; the administrators the simulator uses
  // keep their position
  const { tenantUuid } = await getUserInfo(user)
  const person = await getRandomObject(
    "people",
    { status: Model.STATUS.ACTIVE },
    "uuid familyName givenName ownerTenant { uuid } position { uuid } users { domainUsername }",
    p => p.position || p.ownerTenant?.uuid !== tenantUuid || isSimUser(p)
  )
  const position = await getRandomPosition(user, {
    isFilled: false,
    status: Model.STATUS.ACTIVE,
    type: [Position.TYPE.REGULAR]
  })

  // The cached list may be outdated
  const isFilled =
    position && !!(await getPositionForUpdate(user, position.uuid))?.person

  if (!position || isFilled) {
    console.debug("No positions to fill available")
    return "(nop)"
  } else if (!person) {
    console.debug("No person available to fulfill the position")
    return "(nop)"
  } else {
    const fullName = Person.fullName(person)
    console.debug(
      `Putting ${fullName.green} in position of ${position.name.green}`
    )
    return (
      await runGQL(user, {
        query: `
        mutation($uuid: String!, $person: PersonInput!) {
          putPersonInPosition(uuid: $uuid, person: $person)
        }
      `,
        variables: {
          person: {
            uuid: person.uuid
          },
          uuid: position.uuid
        }
      })
    ).data.putPersonInPosition
  }
}

const deletePersonFromPosition = async function (user) {
  const position = await getRandomPosition(
    user,
    { isFilled: true, type: [Position.TYPE.REGULAR] },
    "uuid name person { familyName givenName users { domainUsername } }",
    p => !p.person || isSimUser(p.person)
  )
  // The cached list may be outdated
  const isFilled =
    position && !!(await getPositionForUpdate(user, position.uuid))?.person

  if (position && isFilled) {
    const fullName = Person.fullName(position.person)
    console.debug(
      `Removing ${fullName.green} from position of ${position.name.green}`
    )
    return (
      await runGQL(user, {
        query: `
        mutation($uuid: String!) {
          deletePersonFromPosition(uuid: $uuid)
        }
      `,
        variables: {
          uuid: position.uuid
        }
      })
    ).data.deletePersonFromPosition
  } else {
    console.debug("No position")
    return "(NOP)"
  }
}

/**
 * Associated a random advisor/interlocutor position with a interlocutor/advisor counter-part at roughly the
 * same bottom-up-level.
 *
 * @param {*} user The user to do the association
 */
const updateAssociatedPosition = async function (user) {
  const variables = () => ({
    isFilled: faker.datatype.boolean(),
    type: [Position.TYPE.REGULAR]
  })
  // for now just take a random position and do not take the organization level into account;
  // the counterpart can be a position of any tenant, the position that is changed is one of the
  // user's own tenant
  const interlocutorPosition = await getRandomObject(
    "positions",
    variables(),
    "uuid name"
  )
  const randomPosition = await getRandomPosition(user, variables())
  const advisorPosition =
    randomPosition && (await getPositionForUpdate(user, randomPosition.uuid))
  if (
    interlocutorPosition &&
    advisorPosition &&
    interlocutorPosition.uuid !== advisorPosition.uuid &&
    !advisorPosition.associatedPositions.some(
      ap => ap.uuid === interlocutorPosition.uuid
    )
  ) {
    console.debug(
      `Associating advisor position ${advisorPosition.name.green} with ${interlocutorPosition.name.green}`
    )

    // update the position associations
    advisorPosition.associatedPositions.push({
      uuid: interlocutorPosition.uuid
    })

    return (
      await runGQL(user, {
        query: `
        mutation($position: PositionInput!) {
          updateAssociatedPosition(position: $position)
        }
      `,
        variables: {
          position: advisorPosition
        }
      })
    ).data.updateAssociatedPosition
  } else {
    console.debug(
      "Did not find an appropriate interlocutor and/or advisor position"
    )
    return null
  }
}

/**
 * Associate a random advisor/interlocutor position with a interlocutor/advisor counter-part at roughly the
 * same bottom-up-level.
 *
 * @param {*} user The user to do the association
 */
const removeAssociatedPosition = async function (user) {
  // for now just take a random position and do not take the organization level into account
  const randomPosition = await getRandomPosition(
    user,
    { isFilled: faker.datatype.boolean(), type: [Position.TYPE.REGULAR] },
    "uuid name associatedPositions { uuid }",
    p => _isEmpty(p.associatedPositions)
  )
  const position =
    randomPosition && (await getPositionForUpdate(user, randomPosition.uuid))
  if (position && !_isEmpty(position.associatedPositions)) {
    const associatedPosition = faker.helpers.arrayElement(
      position.associatedPositions
    )
    const index = position.associatedPositions.indexOf(associatedPosition)

    console.debug(
      `Disassociating position ${
        associatedPosition.name.green
      } from ${position.type.toLowerCase()} position ${position.name.green}`
    )

    // update the position associations
    position.associatedPositions.splice(index, 1)

    return (
      await runGQL(user, {
        query: `
        mutation($position: PositionInput!) {
          updateAssociatedPosition(position: $position)
        }
      `,
        variables: {
          position
        }
      })
    ).data.updateAssociatedPosition
  } else {
    console.debug(
      "Did not find an appropriate interlocutor and/or advisor position"
    )
    return null
  }
}

async function countPositions(user) {
  return (
    await runGQL(user, {
      query: `
      query {
        positionList(query: {
          pageNum: 0,
          pageSize: 1
        }) {
          totalCount
        }
      }
    `,
      variables: {}
    })
  ).data.positionList.totalCount
}

const createPosition = async function (user, grow) {
  if (grow) {
    const count = await countPositions(user)
    if (!grow(count)) {
      console.debug(
        `Skipping create position (currently ${count} positions exist)`
      )
      return "(skipped)"
    }
  }
  return _createPosition(user)
}

const deletePosition = async function (user, grow) {
  if (grow) {
    const count = await countPositions(user)
    if (grow(count)) {
      console.debug(
        `Skipping delete position (currently ${count} positions exist)`
      )
      return "(skipped)"
    }
  }
  return _deactivatePosition(user)
}

/**
 * Gives a random position of the user's own tenant that matches the search variables
 */
async function getRandomPosition(
  user,
  variables,
  fields = "uuid name",
  ignoreCallback = position => false
) {
  const { tenantUuid } = await getUserInfo(user)
  return getRandomObject(
    "positions",
    variables,
    `${fields} organization { ownerTenant { uuid } }`,
    p => p.organization?.ownerTenant?.uuid !== tenantUuid || ignoreCallback(p)
  )
}

export {
  createPosition,
  updatePosition,
  deletePosition,
  putPersonInPosition,
  deletePersonFromPosition,
  updateAssociatedPosition,
  removeAssociatedPosition
}
