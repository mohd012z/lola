"""Open exactly one reviewable HF PR; never merge, deploy or change hardware."""
import os
from pathlib import Path
from huggingface_hub import HfApi, CommitOperationAdd

REPO = "mohd012z/msa-ai-hub"
BASE = "cf35398ed0477503c73ff9d7feec6d061f9bd4b7"
TITLE = "LOLA staging: OpenAI-compatible streaming integration"
FILES = ("app.py", "test_app.py", "README.md")

def main():
    token = os.environ.get("HF_STAGING_TOKEN", "")
    if not token:
        raise SystemExit("HF_STAGING_TOKEN missing")
    api = HfApi(endpoint="https://huggingface.co", token=token)
    identity = api.whoami()
    if identity.get("name") != "mohd012z":
        raise SystemExit("Unexpected HF token identity")
    print("HF authentication verified for expected account")
    info = api.repo_info(REPO, repo_type="space")
    if not info.private or info.sha != BASE:
        raise SystemExit("Space privacy or base SHA changed; review required")
    for discussion in api.get_repo_discussions(REPO, repo_type="space", discussion_type="pull_request", discussion_status="open"):
        if discussion.title == TITLE:
            print(f"Existing review PR: https://huggingface.co/spaces/{REPO}/discussions/{discussion.num}")
            return
    root = Path(__file__).resolve().parent
    result = api.create_commit(repo_id=REPO, repo_type="space", revision="main",
        parent_commit=BASE, create_pr=True,
        commit_message=TITLE,
        commit_description="Staging only. Mock SSE regression tests run in GitHub CI. No merge or hardware change. Real HF proxy/native runtime verification still required. Android PR: https://github.com/mohd012z/lola/pull/260",
        operations=[CommitOperationAdd(path_in_repo=p,path_or_fileobj=str(root/p)) for p in FILES])
    if not result.pr_url:
        raise SystemExit("No PR URL returned")
    print("Review PR created: "+result.pr_url)

if __name__ == "__main__":
    main()
