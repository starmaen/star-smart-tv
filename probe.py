import json, urllib.request, urllib.parse
V='mediatype:movies AND format:(MPEG4 OR "h.264") AND collection:classic_tv'
Q={
 'P1 publicdomain': V+' AND licenseurl:*publicdomain*',
 'P2 complete series': V+' AND title:("complete series" OR "season 1" OR "season one" OR "complete season")',
 'P3 genres': V+' AND subject:(comedy OR drama OR western OR adventure OR sitcom) AND NOT subject:(news OR commercials OR sports OR talk)',
 'P4 kids': V+' AND subject:(cartoon OR animation OR kids OR children) AND NOT subject:(news OR commercials)',
 'P5 subcollections': 'mediatype:movies AND collection:(classic_tv_dramas OR classic_tv_comedies OR classic_tv_westerns OR classic_tv_scifi OR classic_tv_kids)',
}
out=[]
for k,q in Q.items():
    u='https://archive.org/advancedsearch.php?'+urllib.parse.urlencode([('q',q),('fl[]','title'),('sort[]','downloads desc'),('rows','12'),('output','json')])
    try:
        d=json.load(urllib.request.urlopen(u,timeout=60))['response']
        out.append(k+' = '+str(d['numFound']))
        out+=['   '+x.get('title','') for x in d['docs']]
    except Exception as e: out.append(k+' ERR '+str(e))
open('probe.txt','w').write('\n'.join(out))
