# quarkus-rest-virtual-threads Ansible Deployment

Deploys the Quarkus REST virtual-thread benchmark app as a systemd service.

## What It Installs

- Service: `quarkus-rest-virtual-threads.service`
- User/group: `benchmark`
- App directory: `/opt/backend-framework-benchmark/quarkus-rest-virtual-threads`
- Binary directory: `/opt/backend-framework-benchmark/quarkus-rest-virtual-threads/quarkus-app`
- Binary: `/opt/backend-framework-benchmark/quarkus-rest-virtual-threads/quarkus-app/quarkus-run.jar`
- Env file: `/opt/backend-framework-benchmark/quarkus-rest-virtual-threads/quarkus-app/.env`

The systemd unit loads environment variables from the `.env` file in the same directory
as `quarkus-run.jar`.

## Roles

- `prepare`: creates the user/group, deployment root, binary directory, `.env`, and systemd unit; enables the service.
- `deploy`: checks the prepared binary directory exists, builds the Quarkus fast-jar locally, copies `quarkus-app/`, and starts/restarts the service.

## Run

Prepare only:

```bash
ansible-playbook -i host.example.com, ansible/playbook.yml --tags prepare
```

Deploy only:

```bash
ansible-playbook -i host.example.com, ansible/playbook.yml --tags deploy
```

Deploy expects `prepare` to have already created `/opt/backend-framework-benchmark/quarkus-rest-virtual-threads/quarkus-app`.

Prepare and deploy:

```bash
ansible-playbook -i host.example.com, ansible/playbook.yml
```

Run from this project directory: `java/quarkus-rest-virtual-threads`.

## Variables

Common overrides:

```bash
ansible-playbook -i host.example.com, ansible/playbook.yml \
  -e db_host=10.0.0.10 \
  -e db_name=bench \
  -e db_user=bench \
  -e db_pass=bench \
  -e pool_size=50
```

Defaults:

- `app_user=benchmark`
- `app_group=benchmark`
- `app_deploy_root=/opt/backend-framework-benchmark/quarkus-rest-virtual-threads`
- `java_bin=/usr/bin/java`
- `java_opts=-XX:MaxRAMPercentage=75.0`
- `db_host=localhost`
- `db_name=bench`
- `db_user=bench`
- `db_pass=bench`
- `pool_size=50`

Rendered `.env`:

```dotenv
DB_HOST=...
DB_NAME=...
DB_USER=...
DB_PASS=...
POOL_SIZE=...
```
