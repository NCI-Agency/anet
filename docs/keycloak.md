# Setting up Keycloak (user authentication)
This document describes how to configure Keycloak, for [development](#dev), [production](#rh) on a Red Hat platform, and [production with federated users from a Windows Active Directory](#ad).
On development, Keycloak runs in a Docker container, see [build.gradle](../build.gradle) for the available commands. For production, the directory [scripts](../scripts/) contains some convenient scripts for starting Keycloak.

## <a name="dev"></a>Setting up Keycloak for development
The Keycloak container for development has the following set-up (as loaded upon creation of the Keycloak Docker container by loading [ANET-Realm-export.json](../keycloak/import/ANET-realm.json)):

To access the container

### Access Keycloak container

|          |                        |
|----------|------------------------|
| URL      | http://localhost:9080/ |
| username | `admin`                |
| password | `admin`                |

### Realm definition
![Realm definition](images/keycloak-dev-realm.png)

### Confidential client definition (used by the server-side)
![Confidential client definition](images/keycloak-dev-client.png)

The credentials (to be used in [application.yml](../application.yml)):
![Confidential client credentials](images/keycloak-dev-client-creds.png)

### Public client definition (used by the client-side)
![Public client definition](images/keycloak-dev-client-public.png)

### Authentication settings of the realm
![Realm definition](images/keycloak-dev-authentication.png)

### <a name="dev-users"></a>Users defined locally in the realm
The password of each user is the same as their username. Their role comes from their position in ANET, as loaded with the [base data set](dev-setup.md#the-base-data-set), not from Keycloak.

| username           | tenant       | role                                                              |
|--------------------|--------------|-------------------------------------------------------------------|
| `advisor`          | Tenant #1    | Regular user                                                      |
| `andrew`           | Tenant #1    | Superuser                                                         |
| `arthur`           | Tenant #1    | Platform administrator                                            |
| `billie`           | Tenant #1    | Superuser                                                         |
| `bob`              | Tenant #1    | Superuser                                                         |
| `bonny`            | -            | Not in the base data set; for tests that create or onboard a user |
| `creed`            | Tenant #1    | Regular user                                                      |
| `dwight`           | Tenant #1    | Superuser                                                         |
| `elizabeth`        | Tenant #1    | Regular user                                                      |
| `erin`             | Tenant #1    | Regular user                                                      |
| `henry`            | Tenant #1    | Superuser                                                         |
| `inter`            | Tenant #1    | Regular user                                                      |
| `jack`             | Tenant #1    | Regular user                                                      |
| `jacob`            | Tenant #1    | Superuser                                                         |
| `jim`              | Tenant #1    | Superuser                                                         |
| `kevin`            | Tenant #1    | Regular user                                                      |
| `lin`              | Tenant #1    | Regular user                                                      |
| `mads`             | Tenant #1    | ANET administrator                                                |
| `michael`          | Tenant #1    | Platform administrator                                            |
| `mona`             | Tenant #1    | Regular user, for testing moves between tenants                   |
| `newguy`           | -            | Not in the base data set; for tests that create or onboard a user |
| `nick`             | Tenant #1    | Regular user                                                      |
| `nopos`            | Tenant #1    | Regular user without a position                                   |
| `not-in-anet`      | -            | Not in the base data set; for tests that create or onboard a user |
| `quentin`          | Department Q | Regular user                                                      |
| `quinn`            | Department Q | ANET administrator                                                |
| `rebecca`          | Tenant #1    | Superuser                                                         |
| `reina`            | Tenant #1    | Regular user                                                      |
| `reportgirl`       | Tenant #1    | Regular user without a position                                   |
| `reportguy`        | Tenant #1    | Regular user without a position                                   |
| `selena`           | Tenant #1    | Regular user                                                      |
| `testapprover1`    | -            | Not in the base data set; for tests that create or onboard a user |
| `testapprover2`    | -            | Not in the base data set; for tests that create or onboard a user |
| `testcreateperson` | -            | Not in the base data set; for tests that create or onboard a user |
| `yoshie`           | Tenant #1    | Regular user                                                      |

Keycloak only imports the realm when it does not exist yet. So if your container was created before users were added to [ANET-realm.json](../keycloak/import/ANET-realm.json), either add them through the admin console, or re-create the container (this removes any users you added yourself): `./gradlew dockerStopKeycloak dockerRemoveKeycloak dockerConfigureKeycloak dockerStartKeycloak`


## <a name="rh"></a>Setting up Keycloak for production on Red Hat
A Keycloak container running on e.g. a Red Hat platform (where you would define the users locally in Keycloak) can use the following set-up:

### Realm definition
![Realm definition](images/keycloak-rh-realm.png)

### Confidential client definition (used by the server-side)
![Confidential client definition](images/keycloak-rh-client.png)

The credentials to be used in `application.yml` can be found under the **Credentials** tab.

### Public client definition (used by the client-side)
![Public client definition](images/keycloak-rh-client-public.png)

### Authentication settings of the realm
![Realm definition](images/keycloak-rh-authentication.png)

### Users defined locally in the realm
Define your users under the **Users** section of the realm.


## <a name="ad"></a>Setting up Keycloak for with federated users from a Windows Active Directory
See [Kerberos set-up](kerberos.md) on how to integrate the Keycloak server with the AD.

A Keycloak container running on e.g. a Red Hat platform that gets its users from a Windows Active Directory (and can support SSO/Single Sign-On) can use the following set-up:

### Realm definition
![Realm definition](images/keycloak-ad-realm.png)

### Mapping first name from AD to the realm
To get newly on-boarded user's first names correctly mapped from AD to the realm, you may want to add a mapper **first name** to the realm:
![Realm mappers](images/keycloak-ad-realm-mappers.png)
![Realm first name mapper](images/keycloak-ad-realm-first-name-mapper.png)

### Confidential client definition (used by the server-side)
![Confidential client definition](images/keycloak-ad-client.png)

The credentials to be used in `application.yml` can be found under the **Credentials** tab.

### Public client definition (used by the client-side)
![Public client definition](images/keycloak-ad-client-public.png)

### User federation settings of the realm
This is an example configuration to connect to an Active Directory; see [Keycloak documentation](https://www.keycloak.org/docs/latest/server_admin/index.html#_ldap) for additional hints on how to configure it:
![Federation definition](images/keycloak-ad-federation.png)

### Authentication settings of the realm
Take note of the *Kerberos* setting here (necessary if you want to support SSO):
![Realm definition](images/keycloak-ad-authentication.png)
