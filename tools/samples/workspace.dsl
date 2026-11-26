//== file keyword=30 assignment=6 relationship=6 block=11 script=2 errors=0
workspace "Samples" {                               //=> - keys=model,views,name nokeys=person
    model {                                         //=> RELATIONSHIP_SOURCE keys=person,group,!element,archetypes nokeys=views
        client = person "Client"                    //== ASSIGNMENT
        api = softwareSystem "API" {                //== ASSIGNMENT
            web = container "Web" {                 //=> RELATIONSHIP_SOURCE keys=tags,technology nokeys=person,container
                -> api "calls"                      //== RELATIONSHIP
            }                                       //=> RELATIONSHIP_SOURCE keys=tags,technology
            -> client "uses"                        //=> -
        }                                           //=> RELATIONSHIP_SOURCE keys=person,group
        !element api {                              //=> RELATIONSHIP_SOURCE keys=tags,description,container,person
            tags "Rest"                             //== KEYWORD
            db = container "DB"                     //== ASSIGNMENT
        }                                           //=> RELATIONSHIP_SOURCE keys=person,group
        !include frag-model.dsl                     //== KEYWORD
        client -> api "uses"                        //== RELATIONSHIP
                                                    //# @-10 RELATIONSHIP_DESTINATION excluded=client
        client ->                                   //=> RELATIONSHIP_DESTINATION excluded=client
        client -> api                               //=> RELATIONSHIP_DESTINATION excluded=client
                                                    //# @-1 RELATIONSHIP_DESTINATION excluded=client
                                                    //# @-2 RELATIONSHIP_DESTINATION excluded=client
                                                    //# @-3 RELATIONSHIP_DESTINATION excluded=client
        !script groovy {                            //== SCRIPT
            def x = [a: 1]
            x.each { it -> println it }
        }                                           //=> RELATIONSHIP_SOURCE keys=person
        sys = softwareSystem "Sys"                  //== ASSIGNMENT
        !script {                                   //== SCRIPT
            workspace.views.createDefaultViews()
        }
        !script init.groovy                         //== KEYWORD
        after = person "After"                      //== ASSIGNMENT
        pers                                        //# @0 RELATIONSHIP_SOURCE keys=person nokeys=views
    }                                               //=> - keys=model,views,name nokeys=person
    views {                                         //=> - keys=systemContext,dynamic,styles nokeys=person
        !include frag-views.dsl                     //== KEYWORD
        systemLandscape "landscape" {               //=> - keys=include,title,autoLayout nokeys=systemContext
            title "All"                             //== KEYWORD
            autolay                                 //# @0 - keys=autoLayout nokeys=person
        }                                           //=> - keys=systemLandscape,dynamic,theme
        dynamic api "flow" {                        //=> RELATIONSHIP_SOURCE keys=include,exclude,title nokeys=systemContext
            client -> api "calls"                   //== RELATIONSHIP
            animation {                             //=> RELATIONSHIP_SOURCE
                client api                          //=> VIEW_FILTER
            }                                       //=> RELATIONSHIP_SOURCE keys=include
            include *                               //== KEYWORD
            exclude sys                             //=> VIEW_FILTER
            incl                                    //# @0 RELATIONSHIP_SOURCE keys=include
        }                                           //=> - keys=systemContext,deployment,styles
        systemContext sys "context" {               //=> - keys=include
            include client api                      //=> VIEW_FILTER
        }
        styles {                                    //=> - keys=element,relationship nokeys=theme
            !include frag-styles.dsl                //== KEYWORD
        }                                           //=> - keys=styles,theme nokeys=element
    }
}
