"""Offline preparation of explicitly reviewed multilingual training examples.

This prepares data, not model weights. Input JSONL must contain approved,
license, source_id, language, prompt and answer. Approval is an assertion
by the reviewer, not automatic privacy or copyright verification.
"""
import argparse
import hashlib
import json
from pathlib import Path

LANGUAGES = frozenset(('ms', 'en', 'zh', 'ar', 'id'))


def prepare(records):
    splits = {'train': [], 'eval': []}
    seen = set()
    for row in records:
        if not isinstance(row, dict):
            raise ValueError('Each record must be an object')
        if row.get('approved') is not True:
            continue
        fields = ('source_id', 'license', 'language', 'prompt', 'answer')
        if any(not isinstance(row.get(k), str) or not row[k].strip() for k in fields):
            raise ValueError('Approved record has missing required fields')
        language = row['language'].strip().lower()
        if language not in LANGUAGES:
            raise ValueError('Unsupported language label')
        prompt, answer = row['prompt'].strip(), row['answer'].strip()
        key = ' '.join(prompt.split()).casefold()
        if key in seen:
            raise ValueError('Duplicate prompt; review before splitting')
        seen.add(key)
        source = row['source_id'].strip()
        bucket = int(hashlib.sha256(source.encode('utf-8')).hexdigest(), 16) % 5
        split = 'eval' if bucket == 0 else 'train'
        splits[split].append({'language': language, 'source_id': source,
                              'license': row['license'].strip(),
                              'messages': [{'role': 'user', 'content': prompt},
                                           {'role': 'assistant', 'content': answer}]})
    if not splits['train'] or not splits['eval']:
        raise ValueError('Need reviewed examples from more independent sources for train/eval')
    return splits


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('input', type=Path)
    parser.add_argument('output_dir', type=Path)
    args = parser.parse_args()
    with args.input.open(encoding='utf-8') as stream:
        splits = prepare(json.loads(line) for line in stream if line.strip())
    args.output_dir.mkdir(parents=False, exist_ok=False)
    for name, rows in splits.items():
        with (args.output_dir / (name + '.jsonl')).open('x', encoding='utf-8') as stream:
            for row in rows:
                stream.write(json.dumps(row, ensure_ascii=False) + '\n')
    print('Prepared reviewed examples:', {k: len(v) for k, v in splits.items()})


if __name__ == '__main__':
    main()
