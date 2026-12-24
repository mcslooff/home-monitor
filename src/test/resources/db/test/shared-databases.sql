-- Executed by the disposable container entrypoint, not by application Flyway.
-- Database isolation preserves bootstrap/admin/grant and V4-upgrade assumptions.
CREATE DATABASE identitystoreit;
CREATE DATABASE httpusersecurityit;
CREATE DATABASE mqttaccountsecurityit;
CREATE DATABASE packagedapplicationit;
CREATE DATABASE measurementstoreit;
CREATE DATABASE adminbrowserit;
CREATE DATABASE measurementreadit;
CREATE DATABASE airpropertiesbackfillit;
CREATE DATABASE weatherstoreit;
CREATE DATABASE weatherimportit;
CREATE DATABASE weatherpipelineit;
CREATE DATABASE passkeystoreit;
CREATE DATABASE passkeymigrationit;
GRANT ALL PRIVILEGES ON identitystoreit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON httpusersecurityit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON mqttaccountsecurityit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON packagedapplicationit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON measurementstoreit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON adminbrowserit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON measurementreadit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON airpropertiesbackfillit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON weatherstoreit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON weatherimportit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON weatherpipelineit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON passkeystoreit.* TO 'test'@'%';
GRANT ALL PRIVILEGES ON passkeymigrationit.* TO 'test'@'%';
