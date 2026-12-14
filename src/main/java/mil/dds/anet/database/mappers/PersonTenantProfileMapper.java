package mil.dds.anet.database.mappers;

import java.sql.ResultSet;
import java.sql.SQLException;
import mil.dds.anet.beans.PersonTenantProfile;
import org.jdbi.v3.core.mapper.RowMapper;
import org.jdbi.v3.core.statement.StatementContext;

public class PersonTenantProfileMapper implements RowMapper<PersonTenantProfile> {

  @Override
  public PersonTenantProfile map(ResultSet rs, StatementContext ctx) throws SQLException {
    final PersonTenantProfile profile = new PersonTenantProfile();
    profile.setUuid(rs.getString("uuid"));
    profile.setPersonUuid(rs.getString("personUuid"));
    profile.setBiography(rs.getString("biography"));
    profile.setPhoneNumber(PersonMapper.getPhoneNumbers(rs.getString("phoneNumber")));
    return profile;
  }
}
