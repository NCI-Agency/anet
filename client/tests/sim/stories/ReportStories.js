import { faker } from "@faker-js/faker"
import Model from "components/Model"
import _isEmpty from "lodash/isEmpty"
import _isEqual from "lodash/isEqual"
import _uniqWith from "lodash/uniqWith"
import { Location, Position, Report } from "models"
import {
  createHtmlParagraphs,
  fuzzy,
  getRandomObject,
  getUserInfo,
  populate,
  runGQL
} from "../simutils"

const getRandomPerson = async function (isUser, tenantUuid) {
  return await getRandomObject(
    "people",
    { positionType: Object.values(Position.TYPE), isUser },
    "uuid familyName givenName position {uuid name} additionalPositions {uuid name} previousPositions {startTime endTime primary position {uuid name}} tenant {uuid name}",
    person => tenantUuid && person.tenant?.uuid !== tenantUuid
  )
}

// Sensitive information can only be shared within the report's own tenant
async function getAuthorizedMembers(tenantUuid) {
  const authorizedMemberTypes = {
    authorizationGroups: {
      status: Model.STATUS.ACTIVE,
      forSensitiveInformation: true
    },
    organizations: { status: Model.STATUS.ACTIVE },
    people: { status: Model.STATUS.ACTIVE, pendingVerification: false },
    positions: { status: Model.STATUS.ACTIVE }
  }
  const tenantFields = {
    positions: "uuid organization { ownerTenant { uuid } }"
  }
  const getTenantUuid = (type, object) =>
    type === "positions"
      ? object.organization?.ownerTenant?.uuid
      : object.ownerTenant?.uuid
  const nrOfAuthorizedMembers = faker.number.int({ min: 1, max: 5 })
  const authorizedMembers = []
  const authorizedMemberUuids = new Set()
  for (let i = 0; i < nrOfAuthorizedMembers; i++) {
    const authorizedMemberType = faker.helpers.arrayElement(
      Object.keys(authorizedMemberTypes)
    )
    const authorizedMember = await getRandomObject(
      authorizedMemberType,
      authorizedMemberTypes[authorizedMemberType],
      tenantFields[authorizedMemberType] ?? "uuid ownerTenant { uuid }",
      object => getTenantUuid(authorizedMemberType, object) !== tenantUuid
    )
    if (
      authorizedMember?.uuid &&
      !authorizedMemberUuids.has(authorizedMember.uuid)
    ) {
      authorizedMemberUuids.add(authorizedMember.uuid)
      authorizedMembers.push({
        relatedObjectType: authorizedMemberType,
        relatedObjectUuid: authorizedMember.uuid
      })
    }
  }
  return authorizedMembers
}

async function populateReport(user, report, args) {
  const location = await getRandomObject("locations", {
    status: Model.STATUS.ACTIVE,
    type: fuzzy.withProbability(0.75)
      ? Location.LOCATION_TYPES.POINT_LOCATION
      : Location.LOCATION_TYPES.VIRTUAL_LOCATION
  })

  function getReportPosition(person, engagementDate) {
    if (engagementDate) {
      // If we have an engagement date we look in position history
      const engagement = new Date(engagementDate)
      const positionsAtEngagementDate = (person.previousPositions ?? []).filter(
        p => {
          const start = new Date(p.startTime)
          const end = p.endTime ? new Date(p.endTime) : null
          return engagement >= start && (!end || engagement <= end)
        }
      )

      if (positionsAtEngagementDate.length > 0) {
        return faker.helpers.arrayElement(positionsAtEngagementDate).position
      }
    }

    // Fall back to current position and additional positions
    return faker.helpers.arrayElement([
      person.position,
      ...(person.additionalPositions ?? [])
    ])
  }

  // Authors must belong to the tenant that owns the report
  const { tenantUuid } = await getUserInfo(user)

  async function getAttendees(engagementDate) {
    let reportPeople = []
    const author = await getRandomPerson(true, tenantUuid)
    if (author) {
      reportPeople.push({
        ...author,
        primary: true,
        attendee: true,
        interlocutor: false,
        author: true,
        reportPosition: getReportPosition(author, engagementDate)
      })
    }
    const nbOfAdditionalAdvisors = faker.number.int({ min: 0, max: 4 })
    for (let i = 0; i < nbOfAdditionalAdvisors; i++) {
      const advisor = await getRandomPerson()
      if (advisor) {
        reportPeople.push({
          ...advisor,
          primary: false,
          attendee: true,
          interlocutor: false,
          author: false,
          reportPosition: getReportPosition(advisor, engagementDate)
        })
      }
    }

    const nbOfInterlocutors = faker.number.int({ min: 1, max: 5 })
    for (let i = 0; i < nbOfInterlocutors; i++) {
      const interlocutor = await getRandomPerson()
      if (interlocutor) {
        reportPeople.push({
          ...interlocutor,
          primary: false,
          attendee: true,
          interlocutor: true,
          author: false,
          reportPosition: getReportPosition(interlocutor, engagementDate)
        })
      }
    }

    // Make sure attendees are unique
    const seenUuids = []
    reportPeople = reportPeople.filter(a => {
      if (seenUuids.includes(a.uuid)) {
        return false
      } else {
        seenUuids.push(a.uuid)
        return true
      }
    })

    // Make sure we have a primary interlocutor
    const firstInterlocutor = reportPeople.find(a => a.interlocutor)
    if (firstInterlocutor) {
      firstInterlocutor.primary = true
    }
    return reportPeople
  }
  async function getTasks() {
    const reportTasks = []
    const nbOfTasks = faker.number.int({ min: 1, max: 3 })

    for (let i = 0; i < nbOfTasks; i++) {
      reportTasks.push(
        await getRandomObject("tasks", {
          status: Model.STATUS.ACTIVE,
          selectable: true
        })
      )
    }

    return [..._uniqWith(reportTasks, _isEqual)]
  }
  const tasks = await getTasks()
  const engagementDate = fuzzy.withProbability(0.9)
    ? faker.date.past()
    : faker.date.future()
  const reportPeople = await getAttendees(engagementDate)
  const state = fuzzy.withProbability(0.05)
    ? Report.STATE.CANCELLED
    : (args && args.state) || Report.STATE.DRAFT
  const cancelledReason =
    state !== Report.STATE.CANCELLED
      ? null
      : faker.helpers.arrayElement([
          "CANCELLED_BY_ADVISOR",
          "CANCELLED_BY_INTERLOCUTOR",
          "CANCELLED_DUE_TO_TRANSPORTATION",
          "CANCELLED_DUE_TO_FORCE_PROTECTION",
          "CANCELLED_DUE_TO_ROUTES",
          "CANCELLED_DUE_TO_THREAT"
        ])
  const allTenants = faker.datatype.boolean(0.05)
  const tenants = []
  if (!allTenants) {
    const authorTenant = reportPeople.find(a => a.author)?.tenant
    if (authorTenant) {
      tenants.push(authorTenant)
    }
    if (faker.datatype.boolean(0.1)) {
      const randomTenant = await getRandomObject("tenants")
      if (randomTenant && randomTenant.uuid !== authorTenant?.uuid) {
        tenants.push(randomTenant)
      }
    }
  }

  const template = {
    intent: () => faker.lorem.paragraph(),
    engagementDate: engagementDate.toISOString(),
    duration: () => faker.number.int({ min: 1, max: 480 }),
    cancelledReason,
    atmosphere: () =>
      faker.helpers.arrayElement(["POSITIVE", "NEUTRAL", "NEGATIVE"]),
    atmosphereDetails: () => faker.lorem.sentence(),
    location,
    reportPeople,
    tasks,
    reportText: async () => await createHtmlParagraphs(),
    nextSteps: () => faker.lorem.sentence(),
    keyOutcomes: () => faker.lorem.sentence(),
    reportSensitiveInformation: async () => ({
      text: await createHtmlParagraphs()
    }),
    authorizedMembers: async () => await getAuthorizedMembers(tenantUuid),
    state,
    allTenants,
    tenants,
    releasedAt: () => {
      // Set the releasedAt value on a random date between 1 and 7 days after the engagement
      const result = new Date(engagementDate)
      result.setSeconds(
        result.getSeconds() +
          (Math.floor(Math.random() * (60 * 60 * 24 * 7)) + 1)
      )
      return result
    }
  }

  const reportGenerator = await populate(report, template)
  await reportGenerator.intent.always()
  await reportGenerator.engagementDate.always()
  await reportGenerator.duration.often()
  await reportGenerator.cancelledReason.always()
  await reportGenerator.atmosphere.always()
  await reportGenerator.atmosphereDetails.always()
  await reportGenerator.location.always()
  await reportGenerator.reportPeople.always()
  await reportGenerator.tasks.always()
  await reportGenerator.reportText.always()
  await reportGenerator.nextSteps.always()
  await reportGenerator.keyOutcomes.always()
  await reportGenerator.reportSensitiveInformation
    .and()
    .authorizedMembers.rarely()
  await reportGenerator.state.always()
  await reportGenerator.allTenants.always()
  await reportGenerator.tenants.always()
  await reportGenerator.releasedAt.always()

  return report
}

const createReport = async function (user, grow, args) {
  const report = Report.filterClientSideFields(new Report())
  if (await populateReport(user, report, args)) {
    console.debug(`Creating report ${report.intent.green}`)
    const { cancelled, ...reportStripped } = report // TODO: we need to do this more generically

    return (
      await runGQL(user, {
        query:
          "mutation($report: ReportInput!) { createReport(report: $report) { uuid } }",
        variables: { report: reportStripped }
      })
    ).data.createReport
  }
}

const updateDraftReport = async function (user) {
  const { personUuid } = await getUserInfo(user)
  if (!personUuid) {
    console.debug(`${user.name} is not a person in ANET`)
    return null
  }
  const totalCount = (
    await runGQL(user, {
      query: `
      query {
        reportList(query: {
          pageNum: 0,
          pageSize: 1,
          state: ${Report.STATE.DRAFT},
          authorUuid: "${personUuid}"
        }) {
          totalCount
        }
      }
    `,
      variables: {}
    })
  ).data.reportList.totalCount
  if (totalCount === 0) {
    return null
  }
  const random = faker.number.int({ max: totalCount - 1 })
  const reports = (
    await runGQL(user, {
      query: `
      query {
        reportList(query: {
          pageNum: ${random},
          pageSize: 1,
          state: ${Report.STATE.DRAFT},
          authorUuid: "${personUuid}"
        }) {
          list {
            uuid
            intent
            engagementDate
            duration
            keyOutcomes
            nextSteps
            cancelledReason
            atmosphere
            atmosphereDetails
            reportPeople {
              uuid
              author
              primary
              interlocutor
              attendee
            }
          }
        }
      }
    `,
      variables: {}
    })
  ).data.reportList.list
  const report = !_isEmpty(reports) && reports[0]
  if (!report) {
    return null
  }

  if (await populateReport(user, report)) {
    return (
      await runGQL(user, {
        query:
          "mutation($report: ReportInput!) { updateReport(report: $report) { uuid } }",
        variables: { report }
      })
    ).data.updateReport
  }
}

const submitDraftReport = async function (user) {
  const { personUuid } = await getUserInfo(user)
  if (!personUuid) {
    console.debug(`${user.name} is not a person in ANET`)
    return null
  }
  const totalCount = (
    await runGQL(user, {
      query: `
      query {
        reportList(query: {
          pageNum: 0,
          pageSize: 1,
          state: ${Report.STATE.DRAFT},
          authorUuid: "${personUuid}"
        }) {
          totalCount
        }
      }
    `,
      variables: {}
    })
  ).data.reportList.totalCount
  if (totalCount === 0) {
    return null
  }
  const random = faker.number.int({ max: totalCount - 1 })
  const reports = (
    await runGQL(user, {
      query: `
      query {
        reportList(query: {
          pageNum: ${random},
          pageSize: 1,
          state: ${Report.STATE.DRAFT},
          authorUuid: "${personUuid}"
        }) {
          list {
            uuid
          }
        }
      }
    `,
      variables: {}
    })
  ).data.reportList.list
  const report = !_isEmpty(reports) && reports[0]
  if (!report) {
    return null
  }

  return (
    await runGQL(user, {
      query: "mutation($uuid: String!) { submitReport(uuid: $uuid) }",
      variables: { uuid: report.uuid }
    })
  ).data.submitReport
}

const approveReport = async function (user) {
  const { personUuid } = await getUserInfo(user)
  if (!personUuid) {
    console.debug(`${user.name} is not a person in ANET`)
    return null
  }
  const totalCount = (
    await runGQL(user, {
      query: `
      query {
        reportList(query: {
          pageNum: 0,
          pageSize: 1,
          pendingApprovalOf: "${personUuid}"
        }) {
          totalCount
        }
      }
    `,
      variables: {}
    })
  ).data.reportList.totalCount
  if (totalCount === 0) {
    return null
  }
  const random = faker.number.int({ max: totalCount - 1 })
  const reports = (
    await runGQL(user, {
      query: `
      query {
        reportList(query: {
          pageNum: ${random},
          pageSize: 1,
          pendingApprovalOf: "${personUuid}"
        }) {
          list {
            uuid
          }
        }
      }
    `,
      variables: {}
    })
  ).data.reportList.list
  const report = !_isEmpty(reports) && reports[0]
  if (!report) {
    return null
  }

  return (
    await runGQL(user, {
      query: "mutation ($uuid: String!) { approveReport(uuid: $uuid) }",
      variables: { uuid: report.uuid }
    })
  ).data.approveReport
}

export { createReport, updateDraftReport, submitDraftReport, approveReport }
