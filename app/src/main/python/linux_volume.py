"""Private Linux data volumes; never a public Android path. The DB and keys are outside."""
from pathlib import Path
import os

BUCKETS={'Work','Code','Projects','Terminal','General','Recovered','Skills'}

def root(files):
    if not files: raise ValueError('Stockage Linux non initialisé')
    base=Path(files).resolve()
    for component in ('nemesis-linux','volumes'):
        base=base/component
        if base.is_symlink(): raise ValueError('Lien interdit à la racine du volume Linux')
        base.mkdir(mode=0o700,exist_ok=True)
    return base

def bucket(files, name):
    if name not in BUCKETS: raise ValueError('Volume Linux inconnu')
    p=root(files)/name
    if p.is_symlink(): raise ValueError('Lien interdit à la racine du workspace')
    p.mkdir(mode=0o700,exist_ok=True)
    return p

def initialize(files):
    """Move only private, known legacy directories. Never inspect Android shared storage."""
    base=Path(files).resolve(); volume=root(base)
    for old,new in [('workspace','General'),('Work','Work'),('Code','Code'),('project-workspaces','Projects'),('terminal-workspace','Terminal'),('skills','Skills')]:
        src=base/old
        if src.is_symlink() or not src.is_dir(): continue
        target=volume/new
        if target.exists() or target.is_symlink():
            dest=bucket(base,'Recovered');target=dest/old;n=1
            while target.exists() or target.is_symlink():n+=1;target=dest/(old+' ('+str(n)+')')
        src.rename(target)  # same private filesystem: atomic, including after interruption
    for name in BUCKETS:bucket(base,name)
    return volume

def mount(files, workspace=None):
    """Only one scoped Linux workspace can be bound at /workspace, never all filesDir."""
    volume=root(files);raw=Path(workspace) if workspace else bucket(files,'Terminal')
    p=raw.resolve()
    try:parts=p.relative_to(volume).parts
    except ValueError:raise ValueError('Montage hors du volume Linux interdit') from None
    if not ((len(parts)==1 and parts[0] in ('Terminal','General')) or (len(parts)==2 and parts[0] in ('Work','Code','Projects'))):raise ValueError('Workspace Linux invalide')
    if raw.absolute()!=p:raise ValueError('Lien interdit à la racine du montage')
    return p

def listing(directory, limit=201):
    root=Path(directory);items=[]
    if not root.is_dir() or root.is_symlink():return items
    for folder,dirs,files in os.walk(root,followlinks=False):
        dirs[:]=sorted(d for d in dirs if d not in ('.git','node_modules','.gradle','__pycache__') and not (Path(folder)/d).is_symlink())
        for name in sorted(files):
            f=Path(folder)/name
            try:
                if f.is_symlink() or not f.is_file() or root not in f.resolve().parents:continue
                items.append({'name':f.relative_to(root).as_posix(),'size':f.stat().st_size})
            except OSError:continue
            if len(items)>=limit:return items
    return items
