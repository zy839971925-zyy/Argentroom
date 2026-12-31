#!/usr/bin/env python3
"""Avoid a duplicate TEST APK only when GitHub confirms ownership of this exact main push."""
import json
import os
import re
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, Request, build_opener


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None

# The release workflow retains all of its own validation, permissions and signing approval.
# An unavailable API or absent, cancelled or failed run means the normal build still runs.
def version_workflow(gradle):
    match = re.findall(r'^\s*versionName\s*=\s*"(\d+\.\d+\.\d+)"\s*$', gradle, re.M)
    if len(match) != 1:
        return None
    version = match[0]
    return 'v' + version, 'v' + version.replace('.', '') + '-build-only.yml'


def owner(runs, repo, sha, version, filename):
    for run in runs:
        if (run.get('head_sha') == sha and run.get('head_branch') == 'main'
                and run.get('event') == 'push' and run.get('path') == '.github/workflows/' + filename
                and run.get('name') == version + ' ARM64 official release'
                and (run.get('head_repository') or {}).get('full_name') == repo
                and (run.get('status') in {'queued', 'requested', 'waiting', 'pending', 'in_progress'}
                     or (run.get('status') == 'completed' and run.get('conclusion') == 'success'))):
            return int(run['id'])
    return None


def inspect(repo, sha, version_info, get, sleep=time.sleep):
    if (not version_info or not re.fullmatch(r'[0-9a-f]{40}', sha)
            or not re.fullmatch(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+', repo)):
        return None
    version, filename = version_info
    # Actions may expose the sibling workflow a moment after it exposes this workflow.
    for pause in (0, 2, 4):
        if pause:
            sleep(pause)
        try:
            data = get(repo, sha, filename)
            runs = data.get('workflow_runs') if isinstance(data, dict) else None
            if not isinstance(runs, list) or not all(isinstance(row, dict) for row in runs):
                return None
            result = owner(runs, repo, sha, version, filename)
            if result:
                return result
        except HTTPError as exc:
            if exc.code != 404:
                return None
        except (OSError, URLError, KeyError, ValueError, TypeError):
            return None
    return None


def github_runs(repo, sha, filename):
    query = urlencode({'branch': 'main', 'event': 'push', 'head_sha': sha, 'per_page': 20})
    url = 'https://api.github.com/repos/' + repo + '/actions/workflows/' + filename + '/runs?' + query
    req = Request(url, headers={'Accept': 'application/vnd.github+json', 'User-Agent': 'Argentroom-build-owner',
                                'X-GitHub-Api-Version': '2022-11-28',
                                'Authorization': 'Bearer ' + os.environ['GH_TOKEN']})
    with build_opener(NoRedirect).open(req, timeout=4) as response:
        return json.load(response)


def main():
    info = version_workflow(Path('app/build.gradle.kts').read_text())
    run_id = None
    if info and Path('.github/workflows', info[1]).is_file():
        run_id = inspect(os.environ['GITHUB_REPOSITORY'], os.environ['GITHUB_SHA'], info, github_runs)
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf8') as out:
        print('official=' + str(bool(run_id)).lower(), file=out)
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf8') as out:
        print(f'This exact main commit is built by official run #{run_id}; no duplicate test APK.'
              if run_id else 'No official build confirmed for this commit; run the normal test-APK build.', file=out)


if __name__ == '__main__':
    main()
