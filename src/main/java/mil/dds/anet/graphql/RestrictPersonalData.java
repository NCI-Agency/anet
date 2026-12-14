package mil.dds.anet.graphql;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import mil.dds.anet.utils.PersonalData;

/**
 * Gives access to this data in the tenant profile of a person only to those who may see it.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD})
public @interface RestrictPersonalData {
  PersonalData value();
}
