import { gqlEntityFieldsMap } from "constants/GraphQLDefinitions"
import { gql } from "@apollo/client"
import { DEFAULT_PAGE_PROPS, DEFAULT_SEARCH_PROPS } from "actions"
import API from "api"
import AppContext from "components/AppContext"
import Fieldset from "components/Fieldset"
import LinkTo from "components/LinkTo"
import Model from "components/Model"
import {
  mapPageDispatchersToProps,
  PageDispatchersPropType,
  useBoilerplate,
  usePageTitle
} from "components/Page"
import PollingContext from "components/PollingContext"
import RichTextEditor from "components/RichTextEditor"
import { Position } from "models"
import { useContext, useEffect } from "react"
import { legacy_connect as connect } from "react-redux"
import TOUR_SCREENSHOT from "resources/tour-screenshot.png"

const GQL_GET_SUPERUSERS_AND_ADMINS = gql`
  query ($uuid: String, $personQuery: PersonSearchQueryInput) {
    organization(uuid: $uuid) {
      ascendantOrgs(query: { status: ACTIVE }) {
        administratingPositions {
          ${gqlEntityFieldsMap.Position}
          person {
            ${gqlEntityFieldsMap.Person}
          }
        }
      }
    }

    me {
      currentTenant {
        ${gqlEntityFieldsMap.Tenant}
        administrativePositions {
          ${gqlEntityFieldsMap.Position}
          person {
            ${gqlEntityFieldsMap.Person}
          }
        }
      }
    }

    personList(query: $personQuery) {
      list {
        ${gqlEntityFieldsMap.Person}
      }
    }
  }
`

const screenshotCss = {
  width: "100%",
  boxShadow: "0px 0px 10px #aaa"
}

function getAllSuperusers(organization) {
  return Object.values(
    organization.ascendantOrgs?.reduce((acc, o) => {
      o.administratingPositions.forEach(p => (acc[p.uuid] = p))
      return acc
    }, {}) || {}
  )
}

interface HelpProps {
  pageDispatchers?: PageDispatchersPropType
}

const Help = ({ pageDispatchers }: HelpProps) => {
  const { currentUser } = useContext(AppContext)
  const { appSettings } = useContext(PollingContext)
  usePageTitle("Help")
  if (currentUser?.uuid && currentUser?.position?.organization?.uuid) {
    return (
      <HelpFetchSuperusers
        orgUuid={currentUser.position.organization.uuid}
        appSettings={appSettings}
        currentUser={currentUser}
        pageDispatchers={pageDispatchers}
      />
    )
  }
  return (
    <HelpConditional
      appSettings={appSettings}
      currentUser={currentUser}
      pageDispatchers={pageDispatchers}
    />
  )
}

interface HelpFetchSuperusersProps {
  orgUuid: string
  appSettings?: any
  currentUser?: any
  pageDispatchers?: PageDispatchersPropType
}

const HelpFetchSuperusers = ({
  orgUuid,
  appSettings,
  currentUser,
  pageDispatchers
}: HelpFetchSuperusersProps) => {
  // Retrieve superusers and platform administrators
  const { loading, error, data, refetch } = API.useApiQuery(
    GQL_GET_SUPERUSERS_AND_ADMINS,
    {
      uuid: orgUuid,
      personQuery: {
        pageSize: 0,
        pendingVerification: false,
        positionType: Position.TYPE.PLATFORM_ADMINISTRATOR,
        sortBy: "NAME",
        sortOrder: "ASC",
        status: Model.STATUS.ACTIVE
      }
    }
  )
  useEffect(() => {
    refetch()
  }, [refetch, currentUser?.currentTenant])

  return (
    <HelpConditional
      appSettings={appSettings}
      pageDispatchers={pageDispatchers}
      loading={loading}
      error={error}
      data={data}
      orgUuid={orgUuid}
    />
  )
}

interface HelpConditionalProps {
  loading?: boolean
  error?: any
  data?: any
  orgUuid?: string
  appSettings?: any
  pageDispatchers?: PageDispatchersPropType
}

const HelpConditional = ({
  loading,
  error,
  data,
  orgUuid,
  appSettings,
  pageDispatchers
}: HelpConditionalProps) => {
  const helpText = appSettings.HELP_TEXT
  const { done, result } = useBoilerplate({
    loading,
    error,
    modelName: "Organization",
    uuid: orgUuid,
    pageProps: DEFAULT_PAGE_PROPS,
    searchProps: DEFAULT_SEARCH_PROPS,
    pageDispatchers
  })
  if (done) {
    return result
  }

  let superusers = []
  let admins = []
  let platformAdmins = []
  if (data) {
    superusers = getAllSuperusers(data.organization)
      .filter(p => p.person)
      .map(p => p.person)
    admins =
      data.me.currentTenant?.administrativePositions
        ?.map(ap => ap.person)
        .filter(p => p?.status === Model.STATUS.ACTIVE) ?? []
    platformAdmins = data.personList?.list
  }

  return (
    <div className="help-page">
      <Fieldset title="Need help with ANET?">
        <h1 className="help-text">There are a few ways to get help:</h1>

        {helpText && (
          <>
            <h2>Read the help text</h2>
            <RichTextEditor readOnly value={helpText} />
          </>
        )}

        <h2>Use the guided tours</h2>
        <p>
          If you're stuck on a page and you don't know what to do, look for the{" "}
          <strong>"Take a tour"</strong> link near the top of the page.
        </p>
        <img
          src={TOUR_SCREENSHOT}
          alt='Screenshot of "Guided Tour" link'
          style={screenshotCss}
        />

        <h2>
          Contact your superuser, ANET administrator or platform administrator
        </h2>
        <p>
          Your organization's superusers, ANET administrators and platform
          administrators are able to modify a lot of data in the system
          regarding how your organization, position and profile are set up.
        </p>
        <div className="d-flex flex-column mt-3 gap-4">
          <div>
            {superusers.length > 0 && (
              <>
                <b>Your superusers:</b>
                <div className="superusers-list d-flex flex-column gap-2 p-2">
                  {superusers.map(user => (
                    <LinkTo modelType="Person" model={user} key={user.uuid} />
                  ))}
                </div>
              </>
            )}
            {superusers.length === 0 && <em>No superusers found</em>}
          </div>
          <div>
            {admins.length > 0 && (
              <>
                <b>Your ANET admins:</b>
                <div className="admins-list d-flex flex-column gap-2 p-2">
                  {admins.map(user => (
                    <LinkTo modelType="Person" model={user} key={user.uuid} />
                  ))}
                </div>
              </>
            )}
            {admins.length === 0 && <em>No ANET admins found</em>}
          </div>
          <div>
            {platformAdmins.length > 0 && (
              <>
                <b>Your platform admins:</b>
                <div className="platform-admins-list d-flex flex-column gap-2 p-2">
                  {platformAdmins.map(user => (
                    <LinkTo modelType="Person" model={user} key={user.uuid} />
                  ))}
                </div>
              </>
            )}
            {platformAdmins.length === 0 && <em>No platform admins found</em>}
          </div>
        </div>
      </Fieldset>
    </div>
  )
}

export default connect(null, mapPageDispatchersToProps)(Help)
