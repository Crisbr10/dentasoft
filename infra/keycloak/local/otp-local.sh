#!/usr/bin/env bash
# Turns the one-time code (OTP) of the LOCAL Keycloak off or on, so local testing does not need a code at every login.
# realm-dentasoft.json is not changed: it always requires the OTP, and so do the test and production environments.
#
#   off     the login asks only for the password, and nobody is asked to configure an OTP:
#           1. the step auth-otp-form of the flow "dentasoft browser forms" becomes DISABLED;
#           2. the required action CONFIGURE_TOTP of the realm is disabled, so users who have it pending (test users,
#              invitations already sent) skip it.
#   on      puts both back as in realm-dentasoft.json: the step REQUIRED and the required action enabled.
#   status  shows both, changing nothing.
#
# Nothing is deleted: the OTPs users already configured stay, and are asked for again after `on`. The invitations of
# the backend follow dentasoft.keycloak-admin.invitation-configure-otp, which only the local profile turns off.
#
# Local only: it refuses to run unless the Keycloak container has DENTASOFT_KC_LOCAL_USERS_PASSWORD, which only
# compose.local.yml sets, and compose.yml never mounts this folder. Other environments get the realm from
# keycloak-config-cli (M03-T02) and keep the OTP.
#
# Usage, from the repository root, with the local services running:
#   bash infra/keycloak/local/otp-local.sh off|on|status
set -euo pipefail
# Git Bash on Windows would turn the container paths (/tmp/…) of docker commands into Windows paths.
dk() { MSYS_NO_PATHCONV=1 docker "$@"; }

MODE="${1:-}"
case "$MODE" in
    off | on | status) ;;
    *)
        echo "Usage: bash infra/keycloak/local/otp-local.sh off|on|status" >&2
        exit 2
        ;;
esac
CONTAINER="${KEYCLOAK_CONTAINER:-dentasoft-keycloak-1}"

dk exec "$CONTAINER" sh -c 'test -n "${DENTASOFT_KC_LOCAL_USERS_PASSWORD:-}"' || {
    echo "Refused: $CONTAINER is not the local Keycloak of compose.local.yml (it has no DENTASOFT_KC_LOCAL_USERS_PASSWORD)." >&2
    exit 1
}

dk exec -i -e "MODE=$MODE" "$CONTAINER" bash -s <<'SH'
set -euo pipefail
KC=/opt/keycloak/bin/kcadm.sh
CFG=$(mktemp)
R=dentasoft
FLOW="dentasoft%20browser%20forms"
trap 'rm -f "$CFG"' EXIT
$KC config credentials --config "$CFG" --server http://localhost:8080 --realm master \
    --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null 2>&1 || {
    echo "Could not sign in to Keycloak as its bootstrap administrator (KC_BOOTSTRAP_ADMIN_* of the container)." >&2
    exit 1
}
k() { $KC "$@" --config "$CFG"; }

# Reads the steps of the login flow into STEP_ID, STEP_REQUIREMENT and STEP_PRIORITY (the OTP step) and
# PASSWORD_PRIORITY. Plain bash: the image has no awk, jq or python.
read_steps() {
    STEP_ID="" STEP_REQUIREMENT="" STEP_PRIORITY="" PASSWORD_PRIORITY=""
    while IFS=, read -r id provider requirement priority; do
        case "$provider" in
            auth-otp-form) STEP_ID=$id STEP_REQUIREMENT=$requirement STEP_PRIORITY=$priority ;;
            auth-username-password-form) PASSWORD_PRIORITY=$priority ;;
        esac
    done < <(k get "authentication/flows/$FLOW/executions" -r "$R" --fields id,providerId,requirement,priority \
        --format csv --noquotes)
    [ -n "$STEP_ID" ] || { echo "The flow \"dentasoft browser forms\" has no auth-otp-form step." >&2; exit 1; }
}

# Both steps are at the top of the flow, as in realm-dentasoft.json, with numeric priorities and the OTP after the
# password. Anything else is a flow this script does not know, so it changes nothing.
order_is_valid() {
    [[ "$STEP_PRIORITY" =~ ^[0-9]+$ && "$PASSWORD_PRIORITY" =~ ^[0-9]+$ ]] && [ "$STEP_PRIORITY" -gt "$PASSWORD_PRIORITY" ]
}
broken_flow() {
    echo "=> Broken flow: the OTP step (priority ${STEP_PRIORITY:-none}) must come after the password (priority" \
        "${PASSWORD_PRIORITY:-none}). Set it back to the priority of realm-dentasoft.json in the admin console." >&2
    exit 1
}
read_steps
if [ "$MODE" != status ] && ! order_is_valid; then
    echo "Nothing changed." >&2
    broken_flow
fi

case "$MODE" in
    off) REQUIREMENT=DISABLED ENABLED=false ;;
    on) REQUIREMENT=REQUIRED ENABLED=true ;;
esac
if [ "$MODE" != status ]; then
    # Keycloak also takes the priority from this body, and a missing one becomes 0: the OTP step would then run
    # before the password, with no user yet, and every login would fail. So the current priority goes with it.
    k update "authentication/flows/$FLOW/executions" -r "$R" \
        -b "{\"id\":\"$STEP_ID\",\"requirement\":\"$REQUIREMENT\",\"priority\":$STEP_PRIORITY}"
    k update authentication/required-actions/CONFIGURE_TOTP -r "$R" -s "enabled=$ENABLED"
fi

read_steps
ACTION_ENABLED=$(k get authentication/required-actions/CONFIGURE_TOTP -r "$R" --fields enabled --format csv --noquotes)
echo "OTP step in the login (auth-otp-form): $STEP_REQUIREMENT"
echo "Required action CONFIGURE_TOTP:        $([ "$ACTION_ENABLED" = true ] && echo enabled || echo disabled)"
if ! order_is_valid; then
    broken_flow
elif [ "$STEP_REQUIREMENT" = REQUIRED ] && [ "$ACTION_ENABLED" = true ]; then
    echo "=> OTP required, as in realm-dentasoft.json."
elif [ "$STEP_REQUIREMENT" = DISABLED ] && [ "$ACTION_ENABLED" = false ]; then
    echo "=> OTP off in this local Keycloak. Turn it back on with: bash infra/keycloak/local/otp-local.sh on"
else
    echo "=> Mixed state: run 'off' or 'on' to put both together."
fi
SH
