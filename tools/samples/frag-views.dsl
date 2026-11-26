//== file keyword=4 assignment=0 relationship=1 block=2 script=0 errors=0
systemLandscape "extra" {                           //=> - keys=include,title nokeys=dynamic
    include *
    exclude sys                                     //=> VIEW_FILTER
}
dynamic api "steps" {                               //=> RELATIONSHIP_SOURCE keys=include,exclude
    client -> api "calls"                           //== RELATIONSHIP
}
                                                    //=> - keys=systemLandscape,dynamic,styles nokeys=person
