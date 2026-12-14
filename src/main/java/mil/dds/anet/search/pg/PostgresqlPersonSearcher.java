package mil.dds.anet.search.pg;

import mil.dds.anet.beans.search.ISearchQuery.SortOrder;
import mil.dds.anet.beans.search.PersonSearchQuery;
import mil.dds.anet.database.DatabaseHandler;
import mil.dds.anet.search.AbstractPersonSearcher;
import mil.dds.anet.search.AbstractSearchQueryBuilder;
import mil.dds.anet.search.PersonalDataSearch;
import org.springframework.stereotype.Component;

@Component
public class PostgresqlPersonSearcher extends AbstractPersonSearcher {

  public PostgresqlPersonSearcher(DatabaseHandler databaseHandler) {
    super(databaseHandler, new PostgresqlSearchQueryBuilder<>("PostgresqlPersonSearch"));
  }

  @Override
  protected void addTextQuery(PersonSearchQuery query) {
    qb.addSqlArg("anyWordQuery", qb.getFullTextQuery(query.getText()).replace(" & ", " | "));
    addFullTextSearch("people", query.getText(), query.isSortByPresent(),
        new PersonalDataSearch(qb, query.getPrincipal()).getTenantProfileTextQuery(getTsQuery(),
            getTsQuery("anyWordQuery")));
  }

  @Override
  protected void addOrderByClauses(AbstractSearchQueryBuilder<?, ?> qb, PersonSearchQuery query) {
    if (hasTextQuery(query) && !query.isSortByPresent()) {
      // We're doing a full-text search without an explicit sort order,
      // so sort first on the search pseudo-rank.
      qb.addAllOrderByClauses(getOrderBy(SortOrder.DESC, "search_rank"));
    }
    super.addOrderByClauses(qb, query);
  }

}
