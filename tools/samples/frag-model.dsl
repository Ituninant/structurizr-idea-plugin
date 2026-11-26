//== file keyword=8 assignment=3 relationship=2 block=2 script=0 errors=0
user = person "User"                                //== ASSIGNMENT
client -> user                                      //== RELATIONSHIP
                                                    //# @-3 RELATIONSHIP_DESTINATION excluded=client
!include frag-transitive.dsl                        //== KEYWORD
other = softwareSystem "Other" {                    //== ASSIGNMENT
    !include frag-body.dsl
    tags "Shared"
}
store = Database "Store" {                                //== ASSIGNMENT
    !include frag-custom.dsl
}
                                                    //=> RELATIONSHIP_SOURCE keys=person,group,softwareSystem nokeys=views
user ->                                             //=> RELATIONSHIP_DESTINATION excluded=user
pers                                                //# @0 RELATIONSHIP_SOURCE keys=person nokeys=views
