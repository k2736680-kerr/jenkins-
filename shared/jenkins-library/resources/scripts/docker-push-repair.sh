# docker push 失败且报 blob sha256:… not found 时：从本地镜像取出该层，按 registry API 上传到目标仓，再推一次。
# 依赖环境：REGISTRY_USER / REGISTRY_PASSWORD（与 docker login 同一套）。dash 可用。
# 用法：. path/to/docker-push-repair.sh   然后  docker_push_with_blob_repair "$IMAGE"
# 凭据：curl 用临时 --config（chmod 600），不把密码放进 argv；有 bearer 后只用 token。

_curl_registry_user() {
  # curl … 带上 user=，密码不进命令行。其余参数原样传给 curl。
  _cfg=$(mktemp)
  chmod 600 "$_cfg"
  _eu=$(printf '%s' "$REGISTRY_USER" | sed 's/\\/\\\\/g; s/"/\\"/g')
  _ep=$(printf '%s' "$REGISTRY_PASSWORD" | sed 's/\\/\\\\/g; s/"/\\"/g')
  printf 'user = "%s:%s"\n' "$_eu" "$_ep" >"$_cfg"
  set +e
  curl --config "$_cfg" "$@"
  _ec=$?
  set -e
  rm -f "$_cfg"
  return "$_ec"
}

_registry_bearer_token() {
  # $1=host $2=repo $3=actions(pull,push)
  _host=$1
  _repo=$2
  _actions=${3:-pull,push}
  _chal=$(_curl_registry_user -sS -I "https://${_host}/v2/${_repo}/blobs/uploads/" 2>/dev/null | tr -d '\r' || true)
  if ! printf '%s\n' "$_chal" | grep -qi '^www-authenticate:'; then
    _chal=$(curl -sS -I "https://${_host}/v2/" 2>/dev/null | tr -d '\r' || true)
  fi
  _realm=$(printf '%s\n' "$_chal" | sed -n 's/.*[Rr]ealm="\([^"]*\)".*/\1/p' | head -1)
  _service=$(printf '%s\n' "$_chal" | sed -n 's/.*service="\([^"]*\)".*/\1/p' | head -1)
  if [ -z "$_realm" ]; then
    printf '%s' ""
    return 0
  fi
  _scope="repository:${_repo}:${_actions}"
  _curl_registry_user -sS "${_realm}?service=${_service}&scope=${_scope}" \
    | sed -n 's/.*"token":"\([^"]*\)".*/\1/p' | head -1
}

_registry_upload_blob_file() {
  # $1=host $2=repo $3=digest(sha256:…) $4=file
  _host=$1
  _repo=$2
  _digest=$3
  _file=$4
  _tok=$(_registry_bearer_token "$_host" "$_repo" "pull,push")
  if [ -z "$_tok" ]; then
    echo "ERROR: no bearer token for ${_repo}; cannot upload ${_digest}" >&2
    return 1
  fi
  _hdr=$(mktemp)
  _body=$(mktemp)
  curl -sS -D "$_hdr" -o "$_body" -X POST \
    -H "Authorization: Bearer ${_tok}" \
    "https://${_host}/v2/${_repo}/blobs/uploads/" || true
  _loc=$(grep -i '^location:' "$_hdr" | head -1 | sed 's/[Ll]ocation:[[:space:]]*//' | tr -d '\r')
  if [ -z "$_loc" ]; then
    echo "ERROR: start blob upload failed for ${_repo} ${_digest}" >&2
    echo "---- upload-init headers ----" >&2
    cat "$_hdr" >&2
    echo "---- upload-init body ----" >&2
    cat "$_body" >&2
    rm -f "$_hdr" "$_body"
    return 1
  fi
  case "$_loc" in
    http://*|https://*) _put=$_loc ;;
    /*) _put="https://${_host}${_loc}" ;;
    *) _put="https://${_host}/${_loc}" ;;
  esac
  case "$_put" in
    *\?*) _put="${_put}&digest=${_digest}" ;;
    *) _put="${_put}?digest=${_digest}" ;;
  esac
  _ph=$(mktemp)
  _pb=$(mktemp)
  _code=$(curl -sS -D "$_ph" -o "$_pb" -w '%{http_code}' -X PUT \
    -H "Authorization: Bearer ${_tok}" \
    -H "Content-Type: application/octet-stream" \
    --data-binary "@${_file}" "$_put" || echo "000")
  echo "registry upload ${_digest} -> ${_repo} HTTP ${_code}"
  if [ "$_code" != "201" ] && [ "$_code" != "200" ]; then
    echo "ERROR: manual blob upload returned HTTP ${_code} for layer ${_digest} repo=${_repo}" >&2
    echo "---- PUT headers ----" >&2
    cat "$_ph" >&2
    echo "---- PUT body ----" >&2
    cat "$_pb" >&2
    rm -f "$_hdr" "$_body" "$_ph" "$_pb"
    return 1
  fi
  rm -f "$_hdr" "$_body" "$_ph" "$_pb"
  return 0
}

_extract_blob_from_image() {
  # $1=image $2=digest(sha256:…) $3=outfile
  _image=$1
  _digest=$2
  _out=$3
  _hex=${_digest#sha256:}
  _td=$(mktemp -d)
  _tar="${_td}/img.tar"
  docker save -o "$_tar" "$_image"
  mkdir -p "${_td}/x"
  tar -xf "$_tar" -C "${_td}/x"
  if [ -f "${_td}/x/blobs/sha256/${_hex}" ]; then
    cp "${_td}/x/blobs/sha256/${_hex}" "$_out"
    rm -rf "$_td"
    return 0
  fi
  # legacy docker save：对 layer.tar 试 gzip 后哈希
  for _f in "${_td}/x"/*/layer.tar; do
    [ -f "$_f" ] || continue
    _gz="${_td}/layer.gz"
    if gzip -t "$_f" 2>/dev/null; then
      _h=$(sha256sum "$_f" | awk '{print $1}')
      if [ "$_h" = "$_hex" ]; then
        cp "$_f" "$_out"
        rm -rf "$_td"
        return 0
      fi
    else
      gzip -c "$_f" > "$_gz"
      _h=$(sha256sum "$_gz" | awk '{print $1}')
      if [ "$_h" = "$_hex" ]; then
        mv "$_gz" "$_out"
        rm -rf "$_td"
        return 0
      fi
    fi
  done
  echo "ERROR: digest ${_digest} not found inside docker save of ${_image}" >&2
  ls -la "${_td}/x" >&2 || true
  find "${_td}/x" -maxdepth 3 -type f 2>/dev/null | head -40 >&2 || true
  rm -rf "$_td"
  return 1
}

docker_push_with_blob_repair() {
  _image=$1
  if [ -z "$_image" ]; then
    echo "ERROR: docker_push_with_blob_repair: empty image" >&2
    return 1
  fi
  _log=$(mktemp)
  set +e
  docker push "$_image" >"$_log" 2>&1
  _rc=$?
  set -e
  cat "$_log"
  if [ "$_rc" -eq 0 ]; then
    rm -f "$_log"
    return 0
  fi
  # 兜底：偶发 token 失效时重登再推一次（主修复是独立 DOCKER_CONFIG）
  if grep -qiE 'invalid_token|authorization failed|access denied|unauthorized' "$_log"; then
    _ref=$_image
    _no_tag=${_ref%:*}
    _host=${_no_tag%%/*}
    echo "WARN: docker push auth failed; re-login ${_host} then retry once" >&2
    if [ -n "${REGISTRY_PASSWORD-}" ] && [ -n "${REGISTRY_USER-}" ]; then
      printf '%s' "$REGISTRY_PASSWORD" | docker login "$_host" --username "$REGISTRY_USER" --password-stdin >/dev/null || true
    fi
    set +e
    docker push "$_image" >"$_log" 2>&1
    _rc=$?
    set -e
    cat "$_log"
    if [ "$_rc" -eq 0 ]; then
      rm -f "$_log"
      return 0
    fi
  fi
  _digest=$(sed -n 's/.*blob \(sha256:[0-9a-f]\{64\}\) not found.*/\1/p' "$_log" | head -1)
  if [ -z "$_digest" ]; then
    echo "ERROR: docker push failed (not a repairable blob-not-found); exit ${_rc}" >&2
    rm -f "$_log"
    return "$_rc"
  fi
  echo "WARN: docker push blob not found; auto-repair upload ${_digest} then retry"
  _ref=$_image
  _no_tag=${_ref%:*}
  _host=${_no_tag%%/*}
  _repo=${_no_tag#*/}
  _blob=$(mktemp)
  if ! _extract_blob_from_image "$_image" "$_digest" "$_blob"; then
    echo "ERROR: auto-repair failed extracting layer ${_digest} from ${_image}" >&2
    rm -f "$_log" "$_blob"
    return 1
  fi
  if ! _registry_upload_blob_file "$_host" "$_repo" "$_digest" "$_blob"; then
    echo "ERROR: auto-repair manual upload failed for layer ${_digest} image=${_image} repo=${_repo}" >&2
    rm -f "$_log" "$_blob"
    return 1
  fi
  rm -f "$_blob"
  echo "docker push ${_image} (after blob repair)"
  set +e
  docker push "$_image" >"$_log" 2>&1
  _rc=$?
  set -e
  cat "$_log"
  if [ "$_rc" -ne 0 ]; then
    echo "ERROR: docker push still failing after uploading layer ${_digest}; see log above" >&2
  fi
  rm -f "$_log"
  return "$_rc"
}
