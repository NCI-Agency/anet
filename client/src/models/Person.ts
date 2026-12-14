import {
  gqlAllPersonFields,
  gqlAssessmentsFields,
  gqlCustomSensitiveInformationFields,
  gqlEmailAddressesFields,
  gqlEntityAvatarFields,
  gqlEntityFieldsMap,
  gqlNotesFields,
  gqlPreviousPeopleFields,
  gqlPreviousPositionsFields,
  gqlUsersFields
} from "constants/GraphQLDefinitions"
import API from "api"
import Model, {
  createCustomFieldsSchema,
  SENSITIVE_CUSTOM_FIELDS_PARENT,
  yupDate,
  yupEmailAddressesWithValidation
} from "components/Model"
import _isEmpty from "lodash/isEmpty"
import PEOPLE_ICON from "resources/people.png"
import Settings from "settings"
import utils from "utils"
import * as yup from "yup"
import Position from "./Position"

// For the public as well as the tenant profile
const yupPersonEmailAddresses = () =>
  yupEmailAddressesWithValidation(
    "emailAddress",
    "emailAddress error",
    function (address, testContext) {
      const { from } = this
      // The person is the outermost object, also for the tenant profile
      const user = from[from.length - 1].value.user
      const r = utils.handleEmailValidation(address, user)
      return Settings.fields.person.emailAddress?.optional || r.isValid
        ? true
        : testContext.createError({ message: r.message })
    }
  )

const yupPhoneNumber = () =>
  yup
    .array()
    .of(
      yup.object().shape({
        type: yup
          .string()
          .required(
            `You must provide the ${Settings.fields.person.phoneNumber?.label} type`
          )
          .default(""),
        details: yup
          .string()
          .required(
            `You must provide the ${Settings.fields.person.phoneNumber?.label} number`
          )
          .test(
            "phoneNumber",
            "unique phoneNumber",
            function (details, testContext) {
              const { from } = this
              const allPhoneNumbers = from[1].value.phoneNumber
              const allDetails = new Set()
              for (const pn of allPhoneNumbers) {
                if (details === pn.details && allDetails.has(pn.details)) {
                  return testContext.createError({
                    message: `You must provide a unique ${Settings.fields.person.phoneNumber?.label} number`
                  })
                }
                allDetails.add(pn.details)
              }
              return true
            }
          )
          .default("")
      })
    )
    .nullable()
    .default([])
    .label(Settings.fields.person.phoneNumber?.label)

export default class Person extends Model {
  static resourceName = "Person"
  static listName = "personList"
  static getInstanceName = "person"
  static relatedObjectType = "people"

  static assessmentDictionaryPath = "fields.regular.person.assessments"

  static assessmentConfig = Settings.fields.regular.person.assessments

  static customFields = Settings.fields.person.customFields

  static customSensitiveInformation =
    Settings.fields.person.customSensitiveInformation || {}

  // create yup schema for the customFields, based on the customFields config
  static customFieldsSchema = createCustomFieldsSchema(Person.customFields)
  static sensitiveFieldsSchema = createCustomFieldsSchema(
    Person.customSensitiveInformation,
    SENSITIVE_CUSTOM_FIELDS_PARENT
  )

  static advisorShowPageOrderedFields = Person.initShowPageFieldsOrdered(true)
  static regularShowPageOrderedFields = Person.initShowPageFieldsOrdered(false)

  static yupBaseSchema = yup
    .object()
    .shape({
      uuid: yup.string().nullable().default(null),
      givenName: yup
        .string()
        .nullable()
        .when("user", ([user], schema) =>
          !user
            ? schema
            : schema.required(
                `You must provide the ${Settings.fields.person.givenName?.label}`
              )
        )
        .default("")
        .label(Settings.fields.person.givenName?.label),
      familyName: yup
        .string()
        .nullable()
        .required(
          `You must provide the ${Settings.fields.person.familyName?.label}`
        )
        .default("")
        .label(Settings.fields.person.familyName?.label),
      user: yup
        .boolean()
        .default(false)
        .label(Settings.fields.person.user?.label),
      users: yup
        .array()
        .of(
          yup.object().shape({
            address: yup.string().nullable()
          })
        )
        .nullable()
        .default([]),
      emailAddresses: yupPersonEmailAddresses(),
      country: yup
        .object()
        .nullable()
        .when([], (_, schema) =>
          Settings.fields.person.country?.optional
            ? schema
            : schema.required(
                `You must provide the ${Settings.fields.person.country?.label}`
              )
        )
        .default(null)
        .label(Settings.fields.person.country?.label),
      rank: yup
        .string()
        .nullable()
        .required(
          `You must provide the ${Settings.fields.person.rank?.label} (Military rank, CIV and CTR values are available)`
        )
        .default("")
        .label(Settings.fields.person.rank?.label),
      gender: yup
        .string()
        .nullable()
        .when([], (_, schema) =>
          Settings.fields.person.gender?.exclude ||
          Settings.fields.person.gender?.optional
            ? schema
            : schema.required(
                `You must provide the ${Settings.fields.person.gender?.label}`
              )
        )
        .default("")
        .label(Settings.fields.person.gender?.label),
      phoneNumber: yupPhoneNumber(),
      code: yup.string().nullable().default(""),
      endOfTourDate: yupDate
        .nullable()
        .when(
          ["user", "pendingVerification"],
          ([user, pendingVerification], schema) =>
            Settings.fields.person.endOfTourDate?.exclude ||
            Settings.fields.person.endOfTourDate?.optional ||
            !user ||
            !Person.isPendingVerification({ pendingVerification })
              ? schema
              : schema.test(
                  "end-of-tour-date",
                  `The ${Settings.fields.person.endOfTourDate?.label} date must be in the future`,
                  endOfTourDate => endOfTourDate > Date.now()
                )
        )
        .default(null)
        .label(Settings.fields.person.endOfTourDate?.label),
      biography: yup.string().nullable().default(""),
      // When not set, the server keeps it as it is
      tenantProfile: yup
        .object()
        .shape({
          emailAddresses: yupPersonEmailAddresses(),
          phoneNumber: yupPhoneNumber(),
          biography: yup.string().nullable().default("")
        })
        .nullable()
        .default(null),
      position: yup.object().nullable().default({}),
      pendingVerification: yup.boolean().default(false),
      status: yup
        .string()
        .nullable()
        .default(() => Model.STATUS.ACTIVE),
      assessments: yup.array().nullable().default([])
    })
    // not actually in the database, the database contains the JSON customFields
    .concat(Person.customFieldsSchema)
    .concat(Person.sensitiveFieldsSchema)
    .concat(Model.yupSchema)

  static yupSchema = yup
    .object()
    .shape({
      tenantAccessRequest: yup.object().nullable().default(null),
      tenant: yup.object().nullable().default(null)
    })
    .concat(Person.yupBaseSchema)

  static yupOnboardingSchema = yup
    .object()
    .shape({
      tenantAccessRequest: yup
        .object()
        .nullable()
        .required("You must request access to a tenant")
        .default(null),
      tenant: yup.object().nullable().default(null)
    })
    .concat(Person.yupBaseSchema)

  static yupAdminSchema = yup
    .object()
    .shape({
      tenant: yup
        .object()
        .nullable()
        .when(["status", "user"], ([status, user], schema) =>
          status !== Model.STATUS.ACTIVE || !user
            ? schema
            : schema.test(
                "no-tenant",
                "no tenant error",
                (tenant, testContext) => {
                  return tenant?.status !== Model.STATUS.ACTIVE
                    ? testContext.createError({
                        message:
                          "An active user must be a member of an active Tenant"
                      })
                    : true
                }
              )
        )
        .default(null)
    })
    .concat(Person.yupBaseSchema)

  static autocompleteQuery = `
    ${gqlEntityFieldsMap.Person}
    position {
      ${gqlEntityFieldsMap.Position}
      organization {
        ${gqlEntityFieldsMap.Organization}
      }
      location {
        ${gqlEntityFieldsMap.Location}
      }
    }
    tenant {
      ${gqlEntityFieldsMap.Tenant}
    }
  `

  static allFieldsQuery = `
    ${gqlAllPersonFields}
    ${gqlEmailAddressesFields}
    ${gqlEntityAvatarFields}
    ${gqlUsersFields}
    country {
      ${gqlEntityFieldsMap.Location}
    }
    position {
      ${gqlEntityFieldsMap.Position}
      type
      superuserType
      role
      organization {
        ${gqlEntityFieldsMap.Organization}
      }
      associatedPositions {
        ${gqlEntityFieldsMap.Position}
        person {
          ${gqlEntityFieldsMap.Person}
        }
        organization {
          ${gqlEntityFieldsMap.Organization}
        }
      }
    }
    additionalPositions {
      ${gqlEntityFieldsMap.Position}
      organization {
        ${gqlEntityFieldsMap.Organization}
      }
    }
    previousPositions {
      ${gqlPreviousPositionsFields}
      position {
        ${gqlEntityFieldsMap.Position}
        previousPeople {
          ${gqlPreviousPeopleFields}
          person {
            ${gqlEntityFieldsMap.Person}
          }
        }
      }
    }
    tenantAccessRequest {
      ${gqlEntityFieldsMap.Tenant}
    }
    tenant {
      ${gqlEntityFieldsMap.Tenant}
    }
    ${gqlCustomSensitiveInformationFields}
    ${gqlAssessmentsFields}
    ${gqlNotesFields}
  `

  constructor(props) {
    super(Model.fillObject(props, Person.yupSchema))
  }

  static isPendingVerification(person) {
    return person.pendingVerification
  }

  isPendingVerification() {
    return Person.isPendingVerification(this)
  }

  isUnverified() {
    return this.isPendingVerification() || !this.tenant?.uuid
  }

  isPlatformAdmin() {
    return this.position?.type === Position.TYPE.PLATFORM_ADMINISTRATOR
  }

  isAdmin() {
    return [
      Position.TYPE.ADMINISTRATOR,
      Position.TYPE.PLATFORM_ADMINISTRATOR
    ].includes(this.position?.type)
  }

  isSuperuser() {
    return [
      Position.TYPE.SUPERUSER,
      Position.TYPE.ADMINISTRATOR,
      Position.TYPE.PLATFORM_ADMINISTRATOR
    ].includes(this.position?.type)
  }

  isEnhancedSuperuser() {
    return (
      (this.position?.type === Position.TYPE.SUPERUSER &&
        this.position?.superuserType !== Position.SUPERUSER_TYPE.REGULAR) ||
      [
        Position.TYPE.ADMINISTRATOR,
        Position.TYPE.PLATFORM_ADMINISTRATOR
      ].includes(this.position?.type)
    )
  }

  hasAssignedPosition() {
    // has a non-empty position with a non-zero uuid
    return !_isEmpty(this.position) && !!this.position.uuid
  }

  hasActivePosition() {
    return (
      this.hasAssignedPosition() && this.position.status === Model.STATUS.ACTIVE
    )
  }

  // Checks if this user is a valid superuser for a particular organization
  // Must be either
  // - a superuser of CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK type
  // - a superuser administrating this organization
  // - a superuser administrating this organization's (transitive) parent
  hasAdministrativePermissionsForOrganization(org) {
    if (!org) {
      return false
    }
    if (
      this.position?.type === Position.TYPE.SUPERUSER &&
      this.position?.superuserType ===
        Position.SUPERUSER_TYPE.CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK
    ) {
      return true
    }
    if (
      this.position?.type !== Position.TYPE.SUPERUSER ||
      !this.position?.organization
    ) {
      return false
    }
    if (this.position.organizationsAdministrated) {
      const orgsAdministratedUuids =
        this.position.organizationsAdministrated.reduce((acc, org) => {
          acc.push(org.uuid)
          org.descendantOrgs.forEach(descOrg => {
            acc.push(descOrg.uuid)
          })
          return acc
        }, [])
      return orgsAdministratedUuids.includes(org.uuid)
    }
    return false
  }

  // Checks if this user is a valid superuser for a particular task
  // Must be either
  // - an administrator
  // - a superuser of CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK type
  // - a superuser responsible for this task
  // - a superuser responsible for this task's (transitive) parent
  isResponsibleForTask(task) {
    if (!task) {
      return false
    }
    if (this.isAdmin()) {
      return true
    }
    if (
      this.position?.type === Position.TYPE.SUPERUSER &&
      this.position?.superuserType ===
        Position.SUPERUSER_TYPE.CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK
    ) {
      return true
    }
    if (
      this.position?.type !== Position.TYPE.SUPERUSER ||
      !this.position?.organization
    ) {
      return false
    }
    if (this.position.responsibleTasks) {
      const responsibleTasksUuids = this.position.responsibleTasks.reduce(
        (acc, t) => {
          acc.push(t.uuid)
          t.descendantTasks.forEach(descTask => {
            acc.push(descTask.uuid)
          })
          return acc
        },
        []
      )
      return responsibleTasksUuids.includes(task.uuid)
    }
    return false
  }

  iconUrl() {
    return PEOPLE_ICON
  }

  static toString(person) {
    const fullName = Person.fullName(person)
    if (person.rank) {
      return `${person.rank} ${fullName}`
    } else {
      return fullName || person.uuid
    }
  }

  toString() {
    return Person.toString(this)
  }

  static fullName(person, doTrim = false) {
    // A person's full name, combine givenName and familyName (optionally in all caps)
    const allCaps = Settings.fields.person.familyName.allCaps
    if (person?.familyName && person?.givenName) {
      return `${Person.formattedName(person.givenName, doTrim)} ${Person.formattedName(person.familyName, doTrim, allCaps)}`
    } else if (person?.familyName) {
      return Person.formattedName(person.familyName, doTrim, allCaps)
    } else if (person?.givenName) {
      return Person.formattedName(person.givenName, doTrim)
    } else {
      return ""
    }
  }

  static formattedName(
    name: string,
    doTrim: boolean = false,
    allCaps: boolean = false
  ) {
    let r = name
    if (doTrim) {
      r = r.trim()
    }
    return allCaps ? r.toUpperCase() : r
  }

  getNumberOfFieldsInLeftColumn() {
    return Settings.fields[this.user ? "advisor" : "regular"].person
      .numberOfFieldsInLeftColumn
  }

  getShowPageFieldsOrdered() {
    return this.user
      ? Person.advisorShowPageOrderedFields
      : Person.regularShowPageOrderedFields
  }

  /**
   * @returns Keys of fields which should span over 2 columns
   */
  getFullWidthFields() {
    return (
      Settings.fields[this.user ? "advisor" : "regular"].person
        .showAsFullWidthFields || []
    )
  }

  static initShowPageFieldsOrdered(user) {
    const fieldsArrayFromConfig =
      Settings.fields[user ? "advisor" : "regular"].person.showPageOrderedFields

    return Person.filterInvalidShowPageFields(fieldsArrayFromConfig || [], user)
  }

  static filterInvalidShowPageFields(fieldsArrayFromConfig, user) {
    return fieldsArrayFromConfig.filter(field => {
      if (
        Settings.fields.person[field] ||
        Settings.fields.person?.customFields?.[field] ||
        Settings.fields.person?.customSensitiveInformation?.[field]
      ) {
        return true
      }
      API.logOnServer(
        "WARN",
        "Person",
        366,
        `Wrong field name in dictionary.fields.${
          user ? "advisor" : "regular"
        }.showPageOrderedFields, field name: ${field}`
      )
      return false
    })
  }

  getNormalFieldsOrdered() {
    return (
      this.getShowPageFieldsOrdered()
        // filter out custom fields
        .filter(
          key =>
            !Person?.customFields?.[key] &&
            !Person?.customSensitiveInformation?.[key]
        )
    )
  }

  // we want custom fields as an object not array so we can parse it using existing code
  getCustomFieldsOrderedAsObject() {
    return (
      this.getShowPageFieldsOrdered()
        // filter out non-custom fields
        .filter(key => Person?.customFields?.[key])
        .reduce((accum, key) => {
          accum[key] = Person.customFields[key]
          return accum
        }, {})
    )
  }

  // we want custom fields as an object not array so we can parse it using existing code
  getSensitiveFieldsOrderedAsObject() {
    return (
      this.getShowPageFieldsOrdered()
        // filter out non-custom fields
        .filter(key => Person?.customSensitiveInformation?.[key])
        // The server filters protected values by need-to-know, including recorded authors.
        .filter(
          key =>
            !Person.customSensitiveInformation[key].authorizationGroupUuids ||
            this.customSensitiveInformation?.some(
              field => field.customFieldName === key
            )
        )
        .reduce((accum, key) => {
          accum[key] = Person.customSensitiveInformation[key]
          return accum
        }, {})
    )
  }

  getAssessmentDictionaryPath() {
    return Person.assessmentDictionaryPath
  }

  isAuthorizedForAssessment(user, assessmentKey, forReading) {
    if (user.isAdmin()) {
      // ANET admin is authorized for assessments of tenant-less person or person in same tenant
      return utils.isFromNoOrSameTenant(user, this)
    }
    return super.isAuthorizedForAssessment(user, assessmentKey, forReading)
  }

  getAssessmentsConfig() {
    return Person.assessmentConfig || {}
  }

  static FILTERED_CLIENT_SIDE_FIELDS = [
    "authorizationGroups",
    "currentTenant",
    "ownerTenant"
  ]

  /**
   * @returns The phone numbers in the tenant profile, followed by the public ones
   */
  static getAllPhoneNumbers(person) {
    return [
      ...(person?.tenantProfile?.phoneNumber ?? []),
      ...(person?.phoneNumber ?? [])
    ]
  }

  static filterClientSideFields(obj, ...additionalFields) {
    return Model.filterClientSideFields(
      obj,
      ...Person.FILTERED_CLIENT_SIDE_FIELDS,
      ...additionalFields
    )
  }

  filterClientSideFields(...additionalFields) {
    return Person.filterClientSideFields(this, ...additionalFields)
  }

  fixupFields() {
    super.fixupFields()
    if (this.customSensitiveInformation) {
      this[SENSITIVE_CUSTOM_FIELDS_PARENT] = utils.parseSensitiveFields(
        this.customSensitiveInformation
      )
    }
  }

  static isAuthorized(
    user,
    customSensitiveInformationField,
    fieldName,
    person
  ) {
    // Returned values have already been authorized by the server. Their recorded authors
    // can still edit them after leaving a protection community. Counterpart status does
    // not grant access to other protected values (TP-33).
    return (
      person?.customSensitiveInformation?.some(
        field => field.customFieldName === fieldName
      ) || Model.isAuthorized(user, customSensitiveInformationField)
    )
  }

  static getAuthorizedSensitiveFields(
    user,
    customSensitiveInformation,
    person
  ) {
    return Model.getAuthorizedSensitiveFields(
      Person.isAuthorized,
      user,
      customSensitiveInformation,
      person
    )
  }
}
