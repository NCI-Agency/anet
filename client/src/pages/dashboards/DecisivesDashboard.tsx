import { gqlEntityFieldsMap } from "constants/GraphQLDefinitions"
import { gql } from "@apollo/client"
import {
  DEFAULT_PAGE_PROPS,
  DEFAULT_SEARCH_PROPS,
  DEFAULT_SEARCH_QUERY,
  SEARCH_OBJECT_TYPES,
  setSearchQuery
} from "actions"
import API from "api"
import AppContext from "components/AppContext"
import LinkTo from "components/LinkTo"
import Model from "components/Model"
import {
  mapPageDispatchersToProps,
  PageDispatchersPropType,
  useBoilerplate,
  usePageTitle
} from "components/Page"
import {
  deserializeQueryParams,
  getSearchQuery,
  SearchQueryPropType
} from "components/SearchFilters"
import _isEmpty from "lodash/isEmpty"
import { Report } from "models"
import moment from "moment"
import { useContext, useEffect, useMemo, useState } from "react"
import { Card, Table } from "react-bootstrap"
import { legacy_connect as connect } from "react-redux"
import { useParams } from "react-router"
import Settings from "settings"

const GQL_GET_REPORT_LISTS = gql`
  query (
    $reportQuery: ReportSearchQueryInput
    $reportPreviousQuery: ReportSearchQueryInput
  ) {
    currentList: reportList(query: $reportQuery) {
      list {
        uuid
        location {
          uuid
        }
        attendees {
          position {
            uuid
          }
        }
      }
    }
    previousList: reportList(query: $reportPreviousQuery) {
      list {
        uuid
        location {
          uuid
        }
        attendees {
          position {
            uuid
          }
        }
      }
    }
  }
`
// TODO: replace this with a way ask graphql for the content of a set of UUIDs
const GQL_GET_STATIC_DATA = gql`
  query (
    $positionQuery: PositionSearchQueryInput
    $locationQuery: LocationSearchQueryInput
    $taskQuery: TaskSearchQueryInput
  ) {
    positionList(query: $positionQuery) {
      list {
        ${gqlEntityFieldsMap.Position}
      }
    }
    locationList(query: $locationQuery) {
      list {
        ${gqlEntityFieldsMap.Location}
      }
    }
    taskList(query: $taskQuery) {
      list {
        ${gqlEntityFieldsMap.Task}
      }
    }
  }
`

const _SEARCH_PROPS = Object.assign({}, DEFAULT_SEARCH_PROPS, {
  onSearchGoToSearchPage: false,
  searchObjectTypes: [SEARCH_OBJECT_TYPES.REPORTS]
})

interface DecisivesDashboardProps {
  pageDispatchers?: PageDispatchersPropType
}

const DecisivesDashboard = ({ pageDispatchers }: DecisivesDashboardProps) => {
  const { dashboard } = useParams()
  const dashboardSettings = Settings.dashboards.find(o => o.label === dashboard)
  const [dashboardData, setDashboardData] = useState([])
  usePageTitle("Decisives")
  useEffect(() => {
    const [authHeaderName, authHeaderValue] = API._getAuthHeader()
    fetch(dashboardSettings.data, {
      headers: {
        [authHeaderName]: authHeaderValue
      }
    })
      .then(response => response.json())
      .then(setDashboardData)
      .catch(error =>
        console.error(
          "Error fetching",
          dashboardSettings.type,
          "dashboard",
          dashboardSettings.data,
          ":",
          error
        )
      )
  }, [dashboardSettings.data, dashboardSettings.type])

  return (
    <DecisivesDashboardStatic
      dashboardData={dashboardData}
      pageDispatchers={pageDispatchers}
    />
  )
}

interface DecisivesDashboardStaticProps {
  pageDispatchers?: PageDispatchersPropType
  dashboardData?: any[]
}

const DecisivesDashboardStatic = ({
  dashboardData,
  pageDispatchers
}: DecisivesDashboardStaticProps) => {
  const allActive = {
    pageNum: 0,
    pageSize: 0,
    status: Model.STATUS.ACTIVE
  }
  const { loading, error, data } = API.useApiQuery(GQL_GET_STATIC_DATA, {
    positionQuery: allActive,
    locationQuery: allActive,
    taskQuery: allActive
  })
  const { done, result } = useBoilerplate({
    loading,
    error,
    pageDispatchers
  })
  const decisives = useMemo(() => {
    if (!data || !dashboardData) {
      return []
    }
    return dashboardData.map(decisive => {
      return {
        label: decisive.label,
        positions: data.positionList.list.filter(item =>
          decisive.positions.includes(item.uuid)
        ),
        tasks: data.taskList.list.filter(item =>
          decisive.tasks.includes(item.uuid)
        ),
        locations: data.locationList.list.filter(item =>
          decisive.locations.includes(item.uuid)
        )
      }
    })
  }, [dashboardData, data])
  if (done) {
    return result
  }

  return _isEmpty(dashboardData) ? null : (
    <DecisivesDashboardImpl
      decisives={decisives}
      pageDispatchers={pageDispatchers}
    />
  )
}

interface BaseDecisivesDashboardImplProps {
  pageDispatchers?: PageDispatchersPropType
  searchQuery?: SearchQueryPropType
  setSearchQuery: (...args: unknown[]) => unknown
  decisives?: any[]
}

const BaseDecisivesDashboardImpl = ({
  decisives,
  searchQuery,
  setSearchQuery,
  pageDispatchers
}: BaseDecisivesDashboardImplProps) => {
  const { currentUser } = useContext(AppContext)
  let queryParams
  if (searchQuery === DEFAULT_SEARCH_QUERY) {
    // when going from a different page to the decisives page, use the default
    // decisives search query
    queryParams = setDecisivesDefaultSearchQuery()
  } else {
    queryParams = getSearchQuery(searchQuery, currentUser?.currentTenant?.uuid)
  }
  const prevQueryParams = {
    ...queryParams,
    engagementDateEnd: queryParams.engagementDateStart,
    engagementDateStart:
      2 * queryParams.engagementDateStart - queryParams.engagementDateEnd
  }
  const { loading, error, data } = API.useApiQuery(GQL_GET_REPORT_LISTS, {
    reportQuery: {
      pageNum: 0,
      pageSize: 0,
      ...queryParams
    },
    reportPreviousQuery: {
      pageNum: 0,
      pageSize: 0,
      ...prevQueryParams
    }
  })
  const { done, result } = useBoilerplate({
    loading,
    error,
    pageProps: DEFAULT_PAGE_PROPS,
    searchProps: _SEARCH_PROPS,
    pageDispatchers
  })
  const [reportStats, prevReportStats] = useMemo(() => {
    if (!data) {
      return []
    }
    const currentReports = data.currentList.list || []
    const currentStats = currentReports.reduce(
      (counter, report) => {
        counter.locationStats[report.location.uuid] =
          ++counter.locationStats[report.location.uuid] || 1
        report.attendees.reduce((counterNested, attendee) => {
          if (attendee.position) {
            counterNested.positionStats[attendee.position.uuid] =
              ++counterNested.positionStats[attendee.position.uuid] || 1
          }
          return counterNested
        }, counter)
        return counter
      },
      { locationStats: {}, positionStats: {} }
    )
    const previousReports = data.previousList.list || []
    const previousStats = previousReports.reduce(
      (counter, report) => {
        counter.locationStats[report.location.uuid] =
          ++counter.locationStats[report.location.uuid] || 1
        report.attendees.reduce((counterNested, attendee) => {
          if (attendee.position) {
            counterNested.positionStats[attendee.position.uuid] =
              ++counterNested.positionStats[attendee.position.uuid] || 1
          }
          return counterNested
        }, counter)
        return counter
      },
      { locationStats: {}, positionStats: {} }
    )
    return [currentStats, previousStats]
  }, [data])
  if (done) {
    return result
  }
  if (!data) {
    return null
  }

  return (
    <>
      <Card>
        <Card.Header>
          <Card.Title as="h3">People</Card.Title>
        </Card.Header>
        <Card.Body>
          {decisives.map(decisive => (
            <StatsTable
              label={decisive.label}
              key={decisive.label}
              data={decisive.positions}
              contentData={reportStats.positionStats}
              prevContentData={prevReportStats.positionStats}
              itemLabel={item => (
                <LinkTo modelType="Position" model={item}>
                  {item.name}
                </LinkTo>
              )}
            />
          ))}
        </Card.Body>
      </Card>
      <Card>
        <Card.Header>
          <Card.Title as="h3">Places</Card.Title>
        </Card.Header>
        <Card.Body>
          {decisives.map(decisive => (
            <StatsTable
              label={decisive.label}
              key={decisive.label}
              data={decisive.locations}
              contentData={reportStats.locationStats}
              prevContentData={prevReportStats.locationStats}
              itemLabel={item => (
                <LinkTo modelType="Location" model={item}>
                  {item.name}
                </LinkTo>
              )}
            />
          ))}
        </Card.Body>
      </Card>
      <Card>
        <Card.Header>
          <Card.Title as="h3">Processes</Card.Title>
        </Card.Header>
        <Card.Body>{/* <StatsTable data={[]} /> */}</Card.Body>
      </Card>
    </>
  )

  function setDecisivesDefaultSearchQuery() {
    const queryParams = {
      state: [Report.STATE.PUBLISHED],
      engagementDateStart: moment().subtract(8, "d").endOf("day").toISOString(),
      engagementDateEnd: moment().subtract(1, "d").endOf("day").toISOString()
    }
    deserializeQueryParams(
      SEARCH_OBJECT_TYPES.REPORTS,
      queryParams,
      deserializeCallback
    )
    return queryParams
  }

  function deserializeCallback(objectType, filters, text) {
    // We update the Redux state
    setSearchQuery({
      objectType,
      filters,
      text
    })
  }
}

const mapStateToProps = state => ({
  searchQuery: state.searchQuery
})

const mapDispatchToProps = dispatch => ({
  setSearchQuery: searchQuery => dispatch(setSearchQuery(searchQuery))
})

const DecisivesDashboardImpl = connect(
  mapStateToProps,
  mapDispatchToProps
)(BaseDecisivesDashboardImpl)

interface StatsTableProps {
  data: any[]
  itemLabel: (...args: unknown[]) => unknown
  label: string
  contentData: any
  prevContentData: any
}

const StatsTable = ({
  data,
  itemLabel,
  label,
  contentData,
  prevContentData
}: StatsTableProps) => (
  <Table responsive>
    <thead>
      <tr>
        <th>{label}</th>
        {data.map(item => (
          <th key={item.uuid}>{itemLabel(item)}</th>
        ))}
      </tr>
    </thead>
    <tbody>
      <tr>
        <td />
        {data.map(item => {
          const previous = prevContentData[item.uuid] || 0
          const current = contentData[item.uuid] || 0
          const color =
            current > 1.3 * previous
              ? "green"
              : current < 0.7 * previous
                ? "red"
                : "white"
          return (
            <td style={{ backgroundColor: color }} key={item.uuid}>
              {current}/{previous}
            </td>
          )
        })}
      </tr>
    </tbody>
  </Table>
)

export default connect(null, mapPageDispatchersToProps)(DecisivesDashboard)
